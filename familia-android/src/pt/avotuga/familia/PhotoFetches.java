package pt.avotuga.familia;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.util.Log;
import android.util.LruCache;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/**
 * Downloads of the family side of photo sync, all on the photo executor and all through the
 * download rules (PhotoCloud.download + PhotoEncoder.decodeDownloaded): another device's face or
 * box photo (adoption), album thumbnails, and the album list (R4) shown by the card and the sheet.
 * Every method not marked otherwise runs on the main thread.
 */
final class PhotoFetches {
    /** The album list is read again after this long even without a change. */
    private static final long ALBUM_MAX_AGE_MS = 5 * PhotoRules.MINUTE_MS;
    /** Local copies of adopted faces and boxes have the same size as FamilyStore's own copies. */
    private static final int ADOPT_PX = 720;
    private static final int ADOPT_QUALITY = 85;
    private static final int THUMB_QUALITY = 80;
    private static final long RETRY_OFFLINE_MS = 5 * PhotoRules.MINUTE_MS;
    private static final long RETRY_MISSING_MS = 30 * PhotoRules.MINUTE_MS;
    private static final long RETRY_REJECTED_MS = 6 * PhotoRules.HOUR_MS;
    private static final long CHANGED_DEBOUNCE_MS = 300;
    /** Thumbnails are kept as RGB_565 (2 bytes a pixel), at most THUMB_PX on a side. */
    private static final int THUMB_BYTES = PhotoRules.THUMB_PX * PhotoRules.THUMB_PX * 2;
    /** Room for a full album plus one pick still sending, so a full grid never decodes again. */
    private static final int THUMB_CACHE_BYTES = (PhotoRules.CAP_ALBUM_ROWS + PhotoRules.PICK_MAX) * THUMB_BYTES;

    /** The album of one elder as last read (cat null = never read). */
    static final class AlbumState {
        final PhotoRules.Cat cat;
        final List<PhotoCloud.AlbumRow> rows;
        final long loadedAt;

        AlbumState(PhotoRules.Cat cat, List<PhotoCloud.AlbumRow> rows, long loadedAt) {
            this.cat = cat;
            this.rows = rows;
            this.loadedAt = loadedAt;
        }
    }

    private final Context app;
    private final ExecutorService exec;
    private final Handler main;
    private final Map<String, AlbumState> albums = new HashMap<>();
    private final Set<String> albumRequested = new HashSet<>();
    private final Set<String> hidden = new HashSet<>();
    private final Set<String> sent = new HashSet<>();
    private String visibleSheetElder;
    /** The elders of the last kick: thumbnails are cleaned up only once all their albums are read. */
    private final Set<String> knownElders = new HashSet<>();

    private final LruCache<String, Bitmap> thumbs = new LruCache<String, Bitmap>(THUMB_CACHE_BYTES) {
        @Override
        protected int sizeOf(String k, Bitmap b) {
            return b.getByteCount();
        }
    };
    private final Set<String> thumbsLoading = new HashSet<>();
    /** path → device time before which it is not downloaded again. */
    private final Map<String, Long> retryAt = new HashMap<>();
    /** "kind|rowId" → path being adopted. */
    private final Map<String, String> adopting = new HashMap<>();
    private FamilyStore changedStore;
    private final Runnable changed = () -> {
        if (changedStore != null) changedStore.photosChanged();
    };

    PhotoFetches(Context app, ExecutorService exec, Handler main) {
        this.app = app;
        this.exec = exec;
        this.main = main;
    }

    private void changedSoon(FamilyStore store) {
        changedStore = store;
        main.removeCallbacks(changed);
        main.postDelayed(changed, CHANGED_DEBOUNCE_MS);
    }

    private boolean waiting(String path, long now) {
        Long until = retryAt.get(path);
        return until != null && now < until;
    }

    private void retryLater(String path, PhotoRules.Cat cat) {
        long wait = cat == PhotoRules.Cat.NOT_FOUND ? RETRY_MISSING_MS
                : cat == PhotoRules.Cat.BAD_TYPE ? RETRY_REJECTED_MS : RETRY_OFFLINE_MS;
        retryAt.put(path, System.currentTimeMillis() + wait);
    }

    // ==========================================================================================
    // Album list (R4)

    /** The sheet «Su álbum de fotos» is open for this elder (null when closed). */
    void setVisibleSheet(String elderId) {
        visibleSheetElder = elderId;
    }

    /** The card or sheet wants a fresh list at the next kick. */
    void requestAlbum(String elderId) {
        albumRequested.add(elderId);
    }

    AlbumState album(String elderId) {
        return albums.get(elderId);
    }

    /** Which album lists the next kick reads: the open sheet's, a requested one, a stale selected one. */
    Set<String> albumsToRefresh(String selectedElderId, List<String> elderIds) {
        Set<String> out = new HashSet<>();
        knownElders.clear();
        knownElders.addAll(elderIds);
        long now = System.currentTimeMillis();
        if (visibleSheetElder != null) out.add(visibleSheetElder);
        out.addAll(albumRequested);
        albumRequested.clear();
        AlbumState s = albums.get(selectedElderId);
        if (s == null || now - s.loadedAt >= ALBUM_MAX_AGE_MS || now < s.loadedAt) out.add(selectedElderId);
        out.retainAll(elderIds);
        return out;
    }

    /** A new R4 answer. A failed read keeps the rows shown before. */
    void setAlbum(String elderId, PhotoCloud.Album a, PhotoOutbox outbox) {
        long now = System.currentTimeMillis();
        AlbumState old = albums.get(elderId);
        if (a.cat == PhotoRules.Cat.OK) {
            albums.put(elderId, new AlbumState(PhotoRules.Cat.OK, a.rows, now));
            Set<String> listed = new HashSet<>();
            for (PhotoCloud.AlbumRow r : a.rows) listed.add(r.id);
            hidden.retainAll(listed);
            removeStaleThumbs(outbox);
        } else if (a.cat == PhotoRules.Cat.NOT_READY) {
            albums.put(elderId, new AlbumState(PhotoRules.Cat.NOT_READY, new ArrayList<>(), now));
        } else {
            albums.put(elderId, new AlbumState(a.cat, old == null ? new ArrayList<>() : old.rows, now));
        }
    }

    /**
     * Thumbnails no album list and no job needs. Only once the album of every elder has been read,
     * so another grandparent's thumbnails are not deleted just to be downloaded again.
     */
    private void removeStaleThumbs(PhotoOutbox outbox) {
        for (String elderId : knownElders) {
            AlbumState st = albums.get(elderId);
            if (st == null || (st.cat != PhotoRules.Cat.OK && st.cat != PhotoRules.Cat.NOT_READY)) return;
        }
        Set<String> keep = outbox.jobUuids();
        for (AlbumState st : albums.values()) for (PhotoCloud.AlbumRow r : st.rows) keep.add(r.id);
        for (File dir : new File[]{outbox.sentThumbDir(), thumbDir()}) {
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                String uuid = f.getName().endsWith(".jpg") ? f.getName().substring(0, f.getName().length() - 4) : "";
                if (PhotoRules.isValidUuid(uuid) && !keep.contains(uuid)) {
                    f.delete();
                    thumbs.remove(uuid);
                }
            }
        }
    }

    void hideAlbumPhoto(String uuid) {
        hidden.add(uuid);
    }

    boolean isHidden(String uuid) {
        return hidden.contains(uuid);
    }

    /** Album photos this device sent in this session (their tiles read «Enviada»). */
    void markSent(Set<String> uuids) {
        sent.addAll(uuids);
    }

    boolean isSent(String uuid) {
        return sent.contains(uuid);
    }

    // ==========================================================================================
    // Thumbnails

    private File thumbDir() {
        File dir = new File(app.getCacheDir(), "album_thumbs");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    /** The thumbnail of an album photo, or null while it is fetched (one S2, then cached). */
    Bitmap thumb(FamilyStore store, PhotoOutbox outbox, String elderId, String uuid) {
        Bitmap b = thumbs.get(uuid);
        if (b != null) return b;
        for (File f : new File[]{outbox.sentThumbFile(uuid), new File(thumbDir(), uuid + ".jpg")}) {
            if (!f.exists()) continue;
            Bitmap local = decodeLocal(f);
            if (local != null) {
                thumbs.put(uuid, local);
                return local;
            }
        }
        String path = PhotoRules.objectPath(elderId, PhotoRules.KIND_ALBUM, uuid);
        long now = System.currentTimeMillis();
        if (path.isEmpty() || thumbsLoading.contains(uuid) || waiting(path, now) || !store.isCloudConfigured()) return null;
        thumbsLoading.add(uuid);
        String url = store.supabaseUrl(), key = store.supabaseKey();
        File target = new File(thumbDir(), uuid + ".jpg");
        exec.execute(() -> {
            PhotoCloud.Download d = new PhotoCloud(url, key).download(path);
            PhotoRules.Cat cat = d.cat;
            Bitmap t = cat == PhotoRules.Cat.OK ? PhotoEncoder.thumb(d.bytes) : null;
            if (cat == PhotoRules.Cat.OK && t == null) cat = PhotoRules.Cat.BAD_TYPE;
            if (t != null) PhotoOutbox.writeAtomically(target, PhotoEncoder.jpeg(t, THUMB_QUALITY));
            if (cat != PhotoRules.Cat.OK) Log.i(PhotoOutbox.TAG, "album " + PhotoOutbox.shortId(uuid) + " thumb " + cat);
            PhotoRules.Cat result = cat;
            main.post(() -> {
                thumbsLoading.remove(uuid);
                if (t != null) {
                    Bitmap small = t.copy(Bitmap.Config.RGB_565, false);
                    thumbs.put(uuid, small != null ? small : t);
                }
                else retryLater(path, result);
                changedSoon(store);
            });
        });
        return null;
    }

    private static Bitmap decodeLocal(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        try {
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    // ==========================================================================================
    // Adoption of another device's face or box photo

    /**
     * Downloads path for (kind, rowId) and hands it to the store, unless by then a local job exists,
     * the row is gone, or its photo changed since this was queued (localAtQueue).
     */
    void adopt(FamilyStore store, PhotoOutbox outbox, String kind, String rowId, String path, String localAtQueue) {
        String k = kind + "|" + rowId;
        long now = System.currentTimeMillis();
        if (path.equals(adopting.get(k)) || waiting(path, now)) return;
        adopting.put(k, path);
        String url = store.supabaseUrl(), key = store.supabaseKey();
        File dir = new File(app.getCacheDir(), "photo_adopt");
        if (!dir.exists()) dir.mkdirs();
        File target = new File(dir, PhotoRules.uuidOf(path) + ".jpg");
        exec.execute(() -> {
            PhotoCloud.Download d = new PhotoCloud(url, key).download(path);
            PhotoRules.Cat cat = d.cat;
            boolean written = false;
            if (cat == PhotoRules.Cat.OK) {
                Bitmap b = PhotoEncoder.decodeDownloaded(d.bytes, ADOPT_PX);
                if (b == null) cat = PhotoRules.Cat.BAD_TYPE;
                else written = PhotoOutbox.writeAtomically(target, PhotoEncoder.jpeg(b, ADOPT_QUALITY));
            }
            Log.i(PhotoOutbox.TAG, "adopt " + kind + " " + PhotoOutbox.shortId(PhotoRules.uuidOf(path)) + " " + cat);
            PhotoRules.Cat result = written ? PhotoRules.Cat.OK : (cat == PhotoRules.Cat.OK ? PhotoRules.Cat.OFFLINE : cat);
            main.post(() -> {
                if (path.equals(adopting.get(k))) adopting.remove(k);
                if (result != PhotoRules.Cat.OK) {
                    retryLater(path, result);
                    target.delete();
                    return;
                }
                boolean sameCloud = url.equals(store.supabaseUrl()) && key.equals(store.supabaseKey());
                String nowLocal = store.photoObjectOf(kind, rowId);
                if (!sameCloud || outbox.rowJob(kind, rowId) != null || nowLocal == null || !nowLocal.equals(localAtQueue)) {
                    target.delete();
                    return;
                }
                store.applyCloudPhoto(kind, rowId, path, target);
            });
        });
    }
}
