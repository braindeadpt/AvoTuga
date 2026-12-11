package pt.avotuga.familia;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Sends face, box and album photos to her phone. Jobs (PhotoJob) are kept in prefs
 * `familia_photos` with their bytes in filesDir/photo_outbox/, so they survive a restart, and run
 * one after another on this class's own executor «familia-photos», never on FamilyStore's network
 * thread: a photo never delays the 60 s refresh or a normal save.
 *
 * Threading: every method not marked otherwise is called on the main thread. The job list is
 * shared with the executor and the short-lived pick thread of sendAlbum under `lock`.
 */
final class PhotoOutbox {
    static final String TAG = "FamiliaPhotos";
    private static final String PREFS = "familia_photos";
    private static final String KEY_OUTBOX = "outbox";
    private static final String KEY_SENDER = "sender_name";
    private static final String KEY_SENDER_ASKED = "sender_asked";
    private static final String KEY_LINKED = "linked_at";
    private static final String SWEEP_PREFS = "familia_photo_sweep";
    /** A kick is followed by another one when a job becomes due within this time. */
    private static final long SOON_MS = 60_000;
    /** Decode size of a picked album photo before ALBUM_UPLOAD scales it. */
    private static final int ALBUM_DECODE_PX = PhotoRules.ALBUM_MAX_PX;
    /** Decode size of a stored face or box copy for a backfill. */
    private static final int LOCAL_DECODE_PX = 1440;

    private static PhotoOutbox instance;

    static synchronized PhotoOutbox get(Context c) {
        if (instance == null) instance = new PhotoOutbox(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final SharedPreferences prefs;
    private final SharedPreferences sweepPrefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "familia-photos");
        t.setDaemon(true);
        return t;
    });
    private final Object lock = new Object();
    /** Guarded by lock. */
    private List<PhotoJob> jobs = new ArrayList<>();

    /** "kind|rowId" → when this device last linked that photo (for «La verá cuando…»). */
    private final Map<String, Long> linkedAt = new HashMap<>();
    /** "kind|rowId" → the value this device linked or cleared last, held against stale refreshes. */
    private final Map<String, String[]> holds = new HashMap<>();
    /** elderId → album photos being decoded and encoded right now («Preparando…»). */
    private final Map<String, Integer> preparing = new HashMap<>();
    /** elderIds with an album photo landed and «Fotos enviadas para o telemóvel.» not said yet. */
    private final Set<String> sentOwed = new HashSet<>();
    private boolean kickRunning;
    private boolean kickAgain;
    private FamilyStore lastStore;
    private final Runnable soonKick = () -> {
        if (lastStore != null) kick(lastStore);
    };
    final PhotoFetches fetches;

    private PhotoOutbox(Context app) {
        this.app = app;
        this.prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.sweepPrefs = app.getSharedPreferences(SWEEP_PREFS, Context.MODE_PRIVATE);
        this.fetches = new PhotoFetches(app, exec, main);
        loadJobs();
        loadLinked();
        watchNetwork();
    }

    /**
     * When the default network becomes usable (validated: it reaches the internet; also once at
     * start and after a switch between wifi and mobile data) the jobs that failed with no answer
     * run at once, like iOS's NWPathMonitor. A refresh does not notice an outage that happened
     * while the app was in the background, and before validation a retry would only fail again.
     */
    private void watchNetwork() {
        android.net.ConnectivityManager cm = app.getSystemService(android.net.ConnectivityManager.class);
        if (cm == null) return;
        try {
            cm.registerDefaultNetworkCallback(new android.net.ConnectivityManager.NetworkCallback() {
                private boolean usable;

                @Override
                public void onCapabilitiesChanged(android.net.Network network, android.net.NetworkCapabilities caps) {
                    boolean now = caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                    if (now && !usable) networkBack();
                    usable = now;
                }

                @Override
                public void onLost(android.net.Network network) {
                    usable = false;
                }
            }, main);
        } catch (RuntimeException e) {
            // no permission or too many callbacks: the refresh edge (cloudBack) still covers it
            Log.w(TAG, "network watch off " + e.getClass().getSimpleName());
        }
    }

    /** Main thread (the callback runs on main). */
    private void networkBack() {
        if (makeDueOnReconnect("network back") > 0 && lastStore != null) kick(lastStore);
    }

    /** Main thread. Returns how many jobs became due now. */
    private int makeDueOnReconnect(String why) {
        long now = System.currentTimeMillis();
        int due = 0;
        synchronized (lock) {
            List<PhotoJob> next = PhotoJob.dueOnReconnect(jobs, now);
            for (int i = 0; i < next.size(); i++) if (next.get(i) != jobs.get(i)) due++;
            jobs = next;
        }
        if (due > 0) {
            persist();
            Log.i(TAG, why + ": " + due + " waiting now");
        }
        return due;
    }

    ExecutorService executor() {
        return exec;
    }

    // ==========================================================================================
    // Persistence

    private void loadJobs() {
        List<PhotoJob> list = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString(KEY_OUTBOX, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                PhotoJob j = o == null ? null : fromJson(o);
                if (j != null && !PhotoJob.DONE.equals(j.state)) list.add(j);
            }
        } catch (JSONException ignored) {
            // a broken outbox starts empty; the sweep removes what it left in the cloud
        }
        synchronized (lock) {
            jobs = list;
        }
    }

    /**
     * Any thread. Writes the job list as it is now. The write is queued under the lock, so a
     * snapshot taken earlier on another thread can never land after a newer one.
     */
    private void persist() {
        synchronized (lock) {
            JSONArray a = new JSONArray();
            for (PhotoJob j : jobs) a.put(toJson(j));
            prefs.edit().putString(KEY_OUTBOX, a.toString()).apply();
        }
    }

    private static JSONObject toJson(PhotoJob j) {
        JSONObject o = new JSONObject();
        try {
            o.put("jobId", j.jobId).put("op", j.op).put("kind", j.kind).put("rowId", j.rowId)
                    .put("elderId", j.elderId).put("path", j.path).put("oldPath", j.oldPath)
                    .put("sender", j.sender).put("src", j.src).put("createdAt", j.createdAt)
                    .put("uploadedAt", j.uploadedAt).put("attempts", j.attempts).put("nextAt", j.nextAt)
                    .put("state", j.state).put("error", j.error).put("lowQuality", j.lowQuality)
                    .put("unanswered", j.unanswered);
        } catch (JSONException ignored) {
            // only for NaN numbers, which a job never holds
        }
        return o;
    }

    private static PhotoJob fromJson(JSONObject o) {
        PhotoJob j = new PhotoJob();
        j.jobId = FamilyStore.str(o, "jobId", "");
        j.op = FamilyStore.str(o, "op", "");
        j.kind = FamilyStore.str(o, "kind", "");
        j.rowId = FamilyStore.str(o, "rowId", "");
        j.elderId = FamilyStore.str(o, "elderId", "");
        j.path = FamilyStore.str(o, "path", "");
        j.oldPath = FamilyStore.str(o, "oldPath", "");
        j.sender = FamilyStore.str(o, "sender", "");
        j.src = FamilyStore.str(o, "src", "");
        j.createdAt = o.optLong("createdAt", System.currentTimeMillis());
        j.uploadedAt = o.optLong("uploadedAt", 0);
        j.attempts = o.optInt("attempts", 0);
        j.nextAt = o.optLong("nextAt", 0);
        j.state = FamilyStore.str(o, "state", PhotoJob.QUEUED);
        j.error = FamilyStore.str(o, "error", "");
        j.lowQuality = o.optBoolean("lowQuality", false);
        j.unanswered = o.optBoolean("unanswered", false);
        return j.jobId.isEmpty() || j.op.isEmpty() ? null : j;
    }

    private void loadLinked() {
        try {
            JSONObject o = new JSONObject(prefs.getString(KEY_LINKED, "{}"));
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                linkedAt.put(k, o.optLong(k, 0));
            }
        } catch (JSONException ignored) {
            // nothing remembered
        }
    }

    private void saveLinked() {
        prefs.edit().putString(KEY_LINKED, new JSONObject(new HashMap<String, Object>(linkedAt)).toString()).apply();
    }

    private File bytesFile(String jobId) {
        File dir = new File(app.getFilesDir(), "photo_outbox");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, jobId.replaceAll("[^A-Za-z0-9-]", "_") + ".jpg");
    }

    File sentThumbDir() {
        File dir = new File(app.getFilesDir(), "album_sent");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    File sentThumbFile(String uuid) {
        return new File(sentThumbDir(), uuid + ".jpg");
    }

    /** Writes through a temporary file and a rename, so a half-written file is never read. */
    static boolean writeAtomically(File f, byte[] data) {
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        } catch (Exception e) {
            tmp.delete();
            return false;
        }
        return tmp.renameTo(f);
    }

    // ==========================================================================================
    // Jobs

    private static String rowKey(String kind, String rowId) {
        return kind + "|" + rowId;
    }

    /** Photos go only to a connected cloud and a real (not example) grandparent with a usable id. */
    private static boolean eligible(FamilyStore store, String elderId) {
        Models.Elder e = store.elder(elderId);
        return store.isCloudConfigured() && e != null && !e.isSample && PhotoRules.isValidElderId(elderId);
    }

    /** Any thread. Adds job; the jobs it replaces lose their waiting bytes. */
    private void enqueue(PhotoJob job) {
        Set<String> gone = new HashSet<>();
        synchronized (lock) {
            for (PhotoJob j : jobs) gone.add(j.jobId);
            jobs = PhotoJob.supersede(jobs, job, System.currentTimeMillis());
            for (PhotoJob j : jobs) gone.remove(j.jobId);
        }
        for (String id : gone) bytesFile(id).delete();
        persist();
    }

    /** The unfinished or failed set/clear job of this row, or null. Any thread. */
    PhotoJob rowJob(String kind, String rowId) {
        synchronized (lock) {
            for (int i = jobs.size() - 1; i >= 0; i--) {
                PhotoJob j = jobs.get(i);
                if (j.isRowJob(kind, rowId)) return j.copy();
            }
        }
        return null;
    }

    /** The photo uuids of every job (their thumbnails stay). */
    Set<String> jobUuids() {
        Set<String> out = new HashSet<>();
        synchronized (lock) {
            for (PhotoJob j : jobs) out.add(j.uuid());
        }
        return out;
    }

    /** A copy of every job of one elder. */
    List<PhotoJob> jobsFor(String elderId) {
        List<PhotoJob> out = new ArrayList<>();
        synchronized (lock) {
            for (PhotoJob j : jobs) if (j.elderId.equals(elderId)) out.add(j.copy());
        }
        return out;
    }

    /** A new face or box photo (A1/A2): encoded on the executor from photo, then sent. */
    void setPhoto(FamilyStore store, String kind, String rowId, String elderId, String oldPath, Bitmap photo) {
        if (!eligible(store, elderId)) return;
        String path = PhotoRules.objectPath(elderId, kind, PhotoRules.newUuid());
        if (path.isEmpty()) return;
        String src = store.imageFile((PhotoRules.KIND_CONTACTS.equals(kind) ? "contact-" : "box-") + rowId).getAbsolutePath();
        PhotoJob job = PhotoJob.set(kind, rowId, elderId, path, oldPath, src, System.currentTimeMillis());
        enqueue(job);
        exec.execute(() -> prepare(job.jobId, photo));
        kick(store);
    }

    /** «Tirar foto» (A8 removePhoto): R1 null, then S3 of oldPath. */
    void clearPhoto(FamilyStore store, String kind, String rowId, String elderId, String oldPath) {
        if (!eligible(store, elderId)) return;
        enqueue(PhotoJob.clear(kind, rowId, elderId, oldPath, System.currentTimeMillis()));
        kick(store);
    }

    /** A contact or reminder was deleted (A3/A4): its photo column is cleared and its file removed. */
    void rowRemoved(FamilyStore store, String kind, String rowId, String elderId, String path) {
        boolean hasPath = path != null && !path.isEmpty();
        if (!hasPath && rowJob(kind, rowId) == null) return;
        clearPhoto(store, kind, rowId, elderId, path);
    }

    /** «Enviá-la para o telemóvel» for one legacy photo kept only on this device. */
    void sendLocalOne(FamilyStore store, String kind, String rowId, String elderId) {
        if (!eligible(store, elderId)) return;
        String path = PhotoRules.objectPath(elderId, kind, PhotoRules.newUuid());
        if (path.isEmpty()) return;
        String src = store.imageFile((PhotoRules.KIND_CONTACTS.equals(kind) ? "contact-" : "box-") + rowId).getAbsolutePath();
        PhotoJob job = PhotoJob.set(kind, rowId, elderId, path, "", src, System.currentTimeMillis());
        enqueue(job);
        exec.execute(() -> prepare(job.jobId, null));
        kick(store);
    }

    /** «Enviá-las para o telemóvel»: every face and box photo of this elder kept only on this device. */
    void sendLocalOnly(FamilyStore store, String elderId) {
        for (Models.Contact c : store.contactsFor(elderId)) {
            if (isLocalOnly(store, PhotoRules.KIND_CONTACTS, c.id, c.hasPhoto, c.photoObject)) {
                sendLocalOne(store, PhotoRules.KIND_CONTACTS, c.id, elderId);
            }
        }
        for (Models.Reminder r : store.remindersFor(elderId)) {
            if (isLocalOnly(store, PhotoRules.KIND_REMINDERS, r.id, r.hasBoxPhoto, r.photoObject)) {
                sendLocalOne(store, PhotoRules.KIND_REMINDERS, r.id, elderId);
            }
        }
    }

    private boolean isLocalOnly(FamilyStore store, String kind, String rowId, boolean has, String photoObject) {
        return has && (photoObject == null || photoObject.isEmpty()) && rowJob(kind, rowId) == null;
    }

    int localOnlyCount(FamilyStore store, String elderId) {
        if (!eligible(store, elderId)) return 0;
        int n = 0;
        for (Models.Contact c : store.contactsFor(elderId)) {
            if (isLocalOnly(store, PhotoRules.KIND_CONTACTS, c.id, c.hasPhoto, c.photoObject)) n++;
        }
        for (Models.Reminder r : store.remindersFor(elderId)) {
            if (isLocalOnly(store, PhotoRules.KIND_REMINDERS, r.id, r.hasBoxPhoto, r.photoObject)) n++;
        }
        return n;
    }

    /** «Reintentar» on a face or box job. */
    void retryRow(FamilyStore store, String kind, String rowId) {
        retryWhere(store, j -> j.isRowJob(kind, rowId));
    }

    /** «Toca para reintentar» on an album tile. */
    void retryAlbum(FamilyStore store, String uuid) {
        retryWhere(store, j -> PhotoJob.OP_ALBUM_ADD.equals(j.op) && uuid.equals(j.uuid()));
    }

    private interface JobTest {
        boolean test(PhotoJob j);
    }

    private void retryWhere(FamilyStore store, JobTest test) {
        long now = System.currentTimeMillis();
        synchronized (lock) {
            List<PhotoJob> next = new ArrayList<>();
            for (PhotoJob j : jobs) {
                boolean again = test.test(j) && !PhotoJob.DONE.equals(j.state);
                next.add(again ? PhotoJob.retried(j, now) : j);
            }
            jobs = next;
        }
        persist();
        store.photosChanged();
        kick(store);
    }

    /** Executor. Writes the bytes of a set job (from photo, or else its stored local copy). */
    private void prepare(String jobId, Bitmap photo) {
        PhotoJob job = find(jobId);
        if (job == null || bytesFile(jobId).exists()) return;
        Bitmap b = photo != null ? photo : PhotoEncoder.decodeFile(new File(job.src), LOCAL_DECODE_PX);
        byte[] jpeg = b == null ? null : PhotoEncoder.forKind(job.kind, b);
        if (jpeg == null || !writeAtomically(bytesFile(jobId), jpeg)) {
            Log.w(TAG, job.kind + " " + shortId(job.uuid()) + " prepare failed");
            dropJob(jobId);
        }
    }

    private PhotoJob find(String jobId) {
        synchronized (lock) {
            for (PhotoJob j : jobs) if (j.jobId.equals(jobId)) return j.copy();
        }
        return null;
    }

    private void dropJob(String jobId) {
        synchronized (lock) {
            List<PhotoJob> next = new ArrayList<>();
            for (PhotoJob j : jobs) if (!j.jobId.equals(jobId)) next.add(j);
            jobs = next;
        }
        bytesFile(jobId).delete();
        persist();
    }

    // ==========================================================================================
    // Album

    String senderName() {
        return prefs.getString(KEY_SENDER, "");
    }

    void setSenderName(String name) {
        prefs.edit().putString(KEY_SENDER, PhotoRules.filterSenderInput(name)).apply();
    }

    boolean senderAsked() {
        return prefs.getBoolean(KEY_SENDER_ASKED, false);
    }

    void markSenderAsked() {
        prefs.edit().putBoolean(KEY_SENDER_ASKED, true).apply();
    }

    int preparing(String elderId) {
        Integer n = preparing.get(elderId);
        return n == null ? 0 : n;
    }

    /**
     * «Enviar fotos»: each picked photo is decoded, checked and encoded, one at a time, then sent.
     * This runs at once on its own short-lived thread, not on the executor: the picker's read grant
     * (ACTION_GET_CONTENT, API 26-32) ends with the activity, and on the executor the decodes would
     * wait behind uploads and thumbnail downloads.
     */
    void sendAlbum(FamilyStore store, String elderId, List<Uri> uris) {
        if (!eligible(store, elderId) || uris == null || uris.isEmpty()) return;
        List<Uri> picked = new ArrayList<>(uris.subList(0, Math.min(uris.size(), PhotoRules.PICK_MAX)));
        preparing.put(elderId, preparing(elderId) + picked.size());
        store.photosChanged();
        String sender = PhotoRules.cleanSender(senderName());
        new Thread(() -> {
            for (Uri uri : picked) {
                String refusal;
                try {
                    refusal = prepareAlbum(elderId, uri, sender);
                } catch (RuntimeException e) {
                    // A provider that throws must not leave «Preparando…» forever or end the thread.
                    refusal = "Não foi possível abrir essa foto.";
                }
                String shown = refusal;
                main.post(() -> {
                    preparing.put(elderId, Math.max(0, preparing(elderId) - 1));
                    if (shown != null) {
                        // The last photo of the pick was refused: what landed before is said
                        // first, so the refusal is the toast that stays.
                        announceSent(store);
                        store.showToast(shown, FamilyStore.TOAST_WARNING);
                    }
                    store.photosChanged();
                    kick(store);
                });
            }
        }, "familia-pick").start();
    }

    /** Pick thread. Returns the refusal copy, or null when the photo was queued. */
    private String prepareAlbum(String elderId, Uri uri, String sender) {
        Bitmap b = PhotoEncoder.decode(app.getContentResolver(), uri, ALBUM_DECODE_PX);
        if (b == null) return "Não foi possível abrir essa foto.";
        try {
            if (PhotoEncoder.isBlank(b)) return "Esta foto está quase preta. O telemóvel não a mostraria.";
            byte[] jpeg = PhotoEncoder.album(b);
            if (jpeg == null) return "A foto é grande demais.";
            String path = PhotoRules.objectPath(elderId, PhotoRules.KIND_ALBUM, PhotoRules.newUuid());
            if (path.isEmpty()) return "Não foi possível abrir essa foto.";
            PhotoJob job = PhotoJob.albumAdd(elderId, path, sender, System.currentTimeMillis());
            if (!writeAtomically(bytesFile(job.jobId), jpeg)) return "Não foi possível abrir essa foto.";
            // Queued before its thumbnail is written, so a thumbnail clean-up never sees an unknown uuid.
            enqueue(job);
            Bitmap thumb = FamilyStore.scaleToFit(b, PhotoRules.THUMB_PX);
            writeAtomically(sentThumbFile(job.uuid()), PhotoEncoder.jpeg(thumb, 80));
            return null;
        } catch (OutOfMemoryError e) {
            return "A foto é grande demais.";
        }
    }

    /** «Quitar» on an album photo: R3, then S3. The tile goes away now. */
    void removeAlbum(FamilyStore store, String elderId, String uuid) {
        String path = PhotoRules.objectPath(elderId, PhotoRules.KIND_ALBUM, uuid);
        if (path.isEmpty() || !eligible(store, elderId)) return;
        enqueue(PhotoJob.albumRemove(elderId, path, System.currentTimeMillis()));
        fetches.hideAlbumPhoto(uuid);
        store.photosChanged();
        kick(store);
    }

    // ==========================================================================================
    // Cross-device adoption (A6/A7)

    /**
     * The face or box value read from the cloud for one row (§2.6 merge): a pending local change
     * wins, a stale refresh right after this device's own link is ignored, "" removes the local
     * copy of a cloud photo, and another path is downloaded on the executor.
     */
    void adoptCloud(FamilyStore store, String kind, String rowId, String elderId, String localPath, String cloudValue) {
        if (!store.isCloudConfigured()) return;
        String cloud = PhotoRules.cloudPath(elderId, kind, cloudValue);
        String k = rowKey(kind, rowId);
        String[] hold = holds.get(k);
        long now = System.currentTimeMillis();
        String heldPath = hold == null ? null : hold[0];
        long heldUntil = hold == null ? 0 : Long.parseLong(hold[1]);
        PhotoRules.Merge m = PhotoRules.merge(cloud, localPath, rowJob(kind, rowId) != null, heldPath, heldUntil, now);
        if (hold != null && (now >= heldUntil || heldPath.equals(cloud))) holds.remove(k);
        if (m == PhotoRules.Merge.CLEAR_LOCAL) {
            store.clearCloudPhoto(kind, rowId);
        } else if (m == PhotoRules.Merge.ADOPT) {
            fetches.adopt(store, this, kind, rowId, cloud, localPath);
        }
    }

    private void hold(String kind, String rowId, String path) {
        holds.put(rowKey(kind, rowId),
                new String[]{path, String.valueOf(System.currentTimeMillis() + PhotoRules.LINK_HOLD_MS)});
    }

    // ==========================================================================================
    // Kick: run the due jobs, then the sweep, then refresh the album list

    /**
     * The network or the cloud is back: a network became usable, or a refresh succeeded after a
     * failed one (or for the first time since the app started). Jobs whose last try got no answer
     * at all run now instead of waiting out their backoff (PhotoJob.dueOnReconnect); answered
     * failures keep it. Then a kick.
     */
    void cloudBack(FamilyStore store) {
        makeDueOnReconnect("cloud back");
        kick(store);
    }

    /** After each refresh (A5), on enqueue, and when a backoff ends. */
    void kick(FamilyStore store) {
        lastStore = store;
        main.removeCallbacks(soonKick);
        if (!store.isCloudConfigured()) return;
        if (kickRunning) {
            kickAgain = true;
            return;
        }
        kickRunning = true;
        String url = store.supabaseUrl(), key = store.supabaseKey();
        List<String> elderIds = new ArrayList<>();
        for (Models.Elder e : store.elders()) if (!e.isSample && PhotoRules.isValidElderId(e.id)) elderIds.add(e.id);
        Set<String> albumElders = fetches.albumsToRefresh(store.selectedElderId(), elderIds);
        exec.execute(() -> {
            KickResult res = new KickResult();
            try {
                runKick(new PhotoCloud(url, key), elderIds, albumElders, res);
            } catch (RuntimeException e) {
                Log.w(TAG, "kick failed " + e.getClass().getSimpleName());
            }
            main.post(() -> afterKick(store, url, key, res));
        });
    }

    private static final class Linked {
        final String kind, rowId, path, jobId;

        Linked(String kind, String rowId, String path, String jobId) {
            this.kind = kind;
            this.rowId = rowId;
            this.path = path;
            this.jobId = jobId;
        }
    }

    private static final class KickResult {
        final List<Linked> linked = new ArrayList<>();
        final Set<String> albumChanged = new HashSet<>();
        final Set<String> albumAdded = new HashSet<>();
        /** elderIds of albumAdded. */
        final Set<String> albumAddedFor = new HashSet<>();
        int removedOk;
        int removedOffline;
        final Map<String, PhotoCloud.Album> albums = new HashMap<>();
        final Set<String> swept = new HashSet<>();
        final Set<String> sweepAborted = new HashSet<>();
    }

    /** Executor. */
    private void runKick(PhotoCloud cloud, List<String> elderIds, Set<String> albumElders, KickResult res) {
        if (!PhotoCloud.clockKnown() && !elderIds.isEmpty() && hasDueJob()) cloud.albumRowCount(elderIds.get(0));
        Set<String> tried = new HashSet<>();
        PhotoJob job;
        while ((job = nextDue(tried)) != null) {
            tried.add(job.jobId);
            runOne(cloud, job, res);
        }
        for (String elderId : elderIds) sweepIfDue(cloud, elderId, res);
        for (String elderId : res.albumChanged) albumElders.add(elderId);
        for (String elderId : albumElders) res.albums.put(elderId, cloud.album(elderId));
    }

    private boolean hasDueJob() {
        long now = System.currentTimeMillis();
        synchronized (lock) {
            for (PhotoJob j : jobs) if (!j.isFinished() && now >= j.nextAt) return true;
        }
        return false;
    }

    private PhotoJob nextDue(Set<String> tried) {
        long now = System.currentTimeMillis();
        synchronized (lock) {
            for (PhotoJob j : jobs) {
                if (!j.isFinished() && now >= j.nextAt && !tried.contains(j.jobId)) return j.copy();
            }
        }
        return null;
    }

    /** Executor. One step of one job, its result written back (unless it was replaced meanwhile). */
    private void runOne(PhotoCloud cloud, PhotoJob job, KickResult res) {
        if (PhotoJob.OP_ALBUM_ADD.equals(job.op) && !bytesFile(job.jobId).exists()) {
            dropJob(job.jobId);
            return;
        }
        if (PhotoJob.OP_SET.equals(job.op) && !bytesFile(job.jobId).exists()) {
            prepare(job.jobId, null);
            if (find(job.jobId) == null) return;
        }
        replace(job.jobId, j -> {
            j.state = PhotoJob.UPLOADING;
            return j;
        });
        PhotoJob.Outcome out = PhotoJob.run(job, System.currentTimeMillis(), PhotoCloud.serverNow(), cloud,
                j -> readBytes(j.jobId));
        if (out.reencode) {
            byte[] lower = readBytes(job.jobId);
            lower = lower == null ? null : PhotoEncoder.lowerQuality(lower);
            if (lower == null || !writeAtomically(bytesFile(job.jobId), lower)) {
                PhotoJob.fail(out.job, PhotoRules.Cat.TOO_BIG, System.currentTimeMillis());
            }
        }
        PhotoJob result = out.idle ? job : out.job;
        boolean stillThere = replace(job.jobId, j -> result);
        synchronized (lock) {
            if (!out.spawned.isEmpty()) {
                List<PhotoJob> next = new ArrayList<>(jobs);
                next.addAll(out.spawned);
                jobs = next;
            }
        }
        persist();
        if (out.idle) return;
        Log.i(TAG, result.op + " " + result.kind + " " + shortId(result.uuid()) + " " + result.state
                + (result.error.isEmpty() ? "" : " " + result.error));
        if (!stillThere) {
            bytesFile(job.jobId).delete();
            return;
        }
        if (out.linkedPath != null) res.linked.add(new Linked(result.kind, result.rowId, out.linkedPath, result.jobId));
        if (out.albumChanged) res.albumChanged.add(result.elderId);
        if (PhotoJob.OP_ALBUM_ADD.equals(result.op) && PhotoJob.DONE.equals(result.state)) {
            res.albumAdded.add(result.uuid());
            res.albumAddedFor.add(result.elderId);
        }
        if (PhotoJob.OP_ALBUM_REMOVE.equals(result.op)) {
            if (PhotoJob.DONE.equals(result.state)) res.removedOk++;
            else if (result.attempts == 1) res.removedOffline++;
        }
        if (result.isFinished() && !PhotoJob.OP_ALBUM_ADD.equals(result.op)) bytesFile(result.jobId).delete();
        if (PhotoJob.DONE.equals(result.state)) bytesFile(result.jobId).delete();
    }

    private interface JobEdit {
        PhotoJob edit(PhotoJob j);
    }

    /** Replaces the job with this id; false when it is no longer in the list. */
    private boolean replace(String jobId, JobEdit edit) {
        synchronized (lock) {
            List<PhotoJob> next = new ArrayList<>();
            boolean found = false;
            for (PhotoJob j : jobs) {
                if (j.jobId.equals(jobId)) {
                    next.add(edit.edit(j.copy()));
                    found = true;
                } else {
                    next.add(j);
                }
            }
            jobs = next;
            return found;
        }
    }

    private byte[] readBytes(String jobId) {
        File f = bytesFile(jobId);
        if (!f.exists() || f.length() > PhotoRules.MAX_FILE_BYTES) return null;
        try {
            return java.nio.file.Files.readAllBytes(f.toPath());
        } catch (Exception e) {
            return null;
        }
    }

    /** Main thread: model updates, holds, toasts; DONE jobs leave the list only now. */
    private void afterKick(FamilyStore store, String url, String key, KickResult res) {
        kickRunning = false;
        boolean sameCloud = url.equals(store.supabaseUrl()) && key.equals(store.supabaseKey());
        long now = System.currentTimeMillis();
        if (sameCloud) {
            for (Linked l : res.linked) {
                store.setPhotoObject(l.kind, l.rowId, l.path);
                hold(l.kind, l.rowId, l.path);
                if (!l.path.isEmpty()) linkedAt.put(rowKey(l.kind, l.rowId), now);
                else linkedAt.remove(rowKey(l.kind, l.rowId));
            }
            if (!res.linked.isEmpty()) saveLinked();
            for (Map.Entry<String, PhotoCloud.Album> en : res.albums.entrySet()) {
                fetches.setAlbum(en.getKey(), en.getValue(), this);
            }
        }
        fetches.markSent(res.albumAdded);
        removeDone();
        sentOwed.addAll(res.albumAddedFor);
        announceSent(store);
        if (res.removedOk > 0) store.showToast("Foto quitada.", FamilyStore.TOAST_SUCCESS);
        else if (res.removedOffline > 0) store.showToast("Sem ligação. É tirada sozinha quando voltar.", FamilyStore.TOAST_INFO);
        store.photosChanged();
        if (kickAgain) {
            kickAgain = false;
            kick(store);
            return;
        }
        long wait = msUntilNextDue();
        if (wait >= 0 && wait < SOON_MS) main.postDelayed(soonKick, Math.max(1_000, wait));
    }

    private void removeDone() {
        synchronized (lock) {
            List<PhotoJob> next = new ArrayList<>();
            for (PhotoJob j : jobs) if (!PhotoJob.DONE.equals(j.state)) next.add(j);
            jobs = next;
        }
        persist();
    }

    /** «Fotos enviadas para o telemóvel.» once, when an owed grandparent has nothing left preparing or queued. */
    private void announceSent(FamilyStore store) {
        boolean say = false;
        for (String elderId : new ArrayList<>(sentOwed)) {
            if (!PhotoRules.announceAlbumSent(true, preparing(elderId), pendingAlbumAdds(elderId))) continue;
            sentOwed.remove(elderId);
            say = true;
        }
        if (say) store.showToast("Fotos enviadas para o telemóvel.", FamilyStore.TOAST_SUCCESS);
    }

    private int pendingAlbumAdds(String elderId) {
        int n = 0;
        synchronized (lock) {
            for (PhotoJob j : jobs) {
                if (PhotoJob.OP_ALBUM_ADD.equals(j.op) && !j.isFinished() && j.elderId.equals(elderId)) n++;
            }
        }
        return n;
    }

    /** Wait until the next queued job is due; -1 when none is waiting on a timer. */
    private long msUntilNextDue() {
        long now = System.currentTimeMillis();
        long best = -1;
        synchronized (lock) {
            for (PhotoJob j : jobs) {
                if (j.isFinished() || PhotoJob.WAITING_ROW.equals(j.state)) continue;
                long w = Math.max(0, j.nextAt - now);
                if (best < 0 || w < best) best = w;
            }
        }
        return best;
    }

    // ==========================================================================================
    // Sweep: remove files no row points to (failed deletes, crashes, other devices' replaces)

    /** Executor. */
    private void sweepIfDue(PhotoCloud cloud, String elderId, KickResult res) {
        long now = System.currentTimeMillis();
        if (!PhotoRules.sweepDue(sweepPrefs.getLong(elderId, 0), now)) return;
        Set<String> pending = new HashSet<>();
        synchronized (lock) {
            for (PhotoJob j : jobs) {
                if (!j.elderId.equals(elderId)) continue;
                if (PhotoJob.UPLOADING.equals(j.state)) return;
                pending.add(j.path);
                pending.add(j.oldPath);
            }
        }
        long[] serverDate = {0};
        List<PhotoRules.Read<PhotoRules.Listed>> listings = new ArrayList<>();
        for (String kind : PhotoRules.KINDS) listings.add(cloud.list(elderId, kind, serverDate));
        List<PhotoRules.Read<String>> refs = cloud.sweepReferences(elderId);
        List<String> doomed = PhotoRules.sweepPlan(elderId, listings, refs.get(0), refs.get(1), refs.get(2),
                PhotoRules.nonEmpty(pending), serverDate[0]);
        boolean complete = serverDate[0] > 0 && refs.get(0).ok && refs.get(1).ok && refs.get(2).ok;
        for (PhotoRules.Read<PhotoRules.Listed> l : listings) complete &= l.ok;
        if (!complete) {
            // Try again in an hour, not at every refresh.
            sweepPrefs.edit().putLong(elderId, now - PhotoRules.SWEEP_EVERY_MS + PhotoRules.HOUR_MS).apply();
            res.sweepAborted.add(elderId);
            Log.i(TAG, "sweep aborted");
            return;
        }
        int removed = 0;
        for (String path : doomed) {
            PhotoRules.Cat c = cloud.deleteFile(path).cat;
            if (c == PhotoRules.Cat.OK || c == PhotoRules.Cat.NOT_FOUND) removed++;
        }
        sweepPrefs.edit().putLong(elderId, now).apply();
        res.swept.add(elderId);
        Log.i(TAG, "sweep removed " + removed + " of " + doomed.size());
    }

    // ==========================================================================================
    // What the screens show

    /** Editor note of a face or box photo, with the buttons it offers. */
    static final class Note {
        final String text;
        final boolean offerSend;
        final boolean offerRetry;

        Note(String text, boolean offerSend, boolean offerRetry) {
            this.text = text;
            this.offerSend = offerSend;
            this.offerRetry = offerRetry;
        }
    }

    /** null when there is no photo to talk about. */
    Note note(FamilyStore store, String kind, String rowId, String elderId, boolean hasPhoto,
              String photoObject, boolean pickedUnsaved) {
        boolean box = PhotoRules.KIND_REMINDERS.equals(kind);
        String it = box ? "a foto da caixa" : "a foto";
        String It = box ? "A foto da caixa" : "A foto";
        boolean cloud = eligible(store, elderId);
        if (pickedUnsaved) {
            if (!cloud) return new Note(It + " fica neste telemóvel. Quando ligares a nuvem, podes enviá-la para o telemóvel.", false, false);
            return new Note(box ? "Ao guardar, a foto da caixa é enviada para o telemóvel e aparece na hora de a tomar."
                    : "Ao guardar, a foto é enviada para o telemóvel e aparece no botão de chamada e na lista.", false, false);
        }
        PhotoJob job = rowJob(kind, rowId);
        if (job != null && PhotoJob.OP_SET.equals(job.op)) {
            boolean offline = PhotoRules.Cat.OFFLINE.name().equals(job.error);
            if (PhotoJob.FAILED.equals(job.state) || (!job.error.isEmpty() && !offline)) {
                return new Note("Não foi possível enviar " + it + ": " + PhotoRules.reason(job.error) + ".", false, true);
            }
            if (offline) return new Note("Sem ligação. " + It + " é enviada sozinha quando voltar.", false, false);
            return new Note("A enviar " + it + " para o telemóvel…", false, false);
        }
        if (photoObject != null && !photoObject.isEmpty()) {
            String text = box ? "Foto da caixa enviada para o telemóvel." : "Foto enviada para o telemóvel.";
            Long linked = linkedAt.get(rowKey(kind, rowId));
            Models.Elder e = store.elder(elderId);
            if (linked != null && e != null && e.telemetryUpdatedAt < linked) text += " Vai vê-la quando o telemóvel se ligar.";
            return new Note(text, false, false);
        }
        if (!hasPhoto) return null;
        if (!cloud) return new Note(It + " fica neste telemóvel. Quando ligares a nuvem, podes enviá-la para o telemóvel.", false, false);
        return new Note(box ? "Esta foto da caixa só está neste telemóvel." : "Esta foto só está neste telemóvel.", true, false);
    }

    static String shortId(String uuid) {
        return uuid == null || uuid.length() < 8 ? "-" : uuid.substring(0, 8);
    }
}
