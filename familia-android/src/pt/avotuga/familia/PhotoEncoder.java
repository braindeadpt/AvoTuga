package pt.avotuga.familia;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

/**
 * Turns picked or stored pictures into the bytes that travel: always decoded from pixels with the
 * EXIF orientation baked in, then written by Bitmap.compress, which writes no EXIF, GPS or camera
 * data. The picker's original bytes are never uploaded. Sizes: PhotoRules (FACE, BOX, ALBUM).
 */
final class PhotoEncoder {
    private PhotoEncoder() {}

    /** A picked picture, long edge at most maxSide, upright; null when it cannot be read. */
    static Bitmap decode(ContentResolver cr, Uri uri, int maxSide) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                ImageDecoder.Source src = ImageDecoder.createSource(cr, uri);
                // ImageDecoder applies the EXIF orientation itself.
                return ImageDecoder.decodeBitmap(src, (decoder, info, s) -> {
                    int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                    int longest = Math.max(w, h);
                    if (longest > maxSide) {
                        float f = maxSide / (float) longest;
                        decoder.setTargetSize(Math.max(1, Math.round(w * f)), Math.max(1, Math.round(h * f)));
                    }
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream is = cr.openInputStream(uri)) {
                BitmapFactory.decodeStream(is, null, o);
            }
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = PhotoRules.sampleSize(o.outWidth, o.outHeight, maxSide);
            Bitmap b;
            try (InputStream is = cr.openInputStream(uri)) {
                b = BitmapFactory.decodeStream(is, null, o2);
            }
            return b == null ? null : rotateForExif(cr, uri, FamilyStore.scaleToFit(b, maxSide));
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    /** Turns b upright using the EXIF orientation of uri (BitmapFactory ignores it). Never throws. */
    static Bitmap rotateForExif(ContentResolver cr, Uri uri, Bitmap b) {
        if (b == null) return null;
        try (InputStream is = cr.openInputStream(uri)) {
            if (is == null) return b;
            return applyOrientation(b, new ExifInterface(is).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL));
        } catch (Exception | OutOfMemoryError e) {
            return b;
        }
    }

    private static Bitmap applyOrientation(Bitmap b, int orientation) {
        Matrix m = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90: m.postRotate(90); break;
            case ExifInterface.ORIENTATION_ROTATE_180: m.postRotate(180); break;
            case ExifInterface.ORIENTATION_ROTATE_270: m.postRotate(270); break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: m.postScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: m.postRotate(90); m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: m.postRotate(270); m.postScale(-1, 1); break;
            default: return b;
        }
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    /** A JPEG file of this app (the local face or box copy), upright, long edge at most maxSide. */
    static Bitmap decodeFile(File f, int maxSide) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = PhotoRules.sampleSize(o.outWidth, o.outHeight, maxSide);
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
            if (b == null) return null;
            int orientation;
            try (InputStream is = new FileInputStream(f)) {
                orientation = new ExifInterface(is).getAttributeInt(ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL);
            } catch (Exception e) {
                orientation = ExifInterface.ORIENTATION_NORMAL;
            }
            return applyOrientation(FamilyStore.scaleToFit(b, maxSide), orientation);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    /**
     * Downloaded JPEG bytes (already capped at MAX_FILE_BYTES) checked and decoded: magic bytes,
     * MAX_SIDE / MAX_PIXELS before decoding, sampled to at least targetPx, upright. null = rejected.
     */
    static Bitmap decodeDownloaded(byte[] jpeg, int targetPx) {
        if (!PhotoRules.isJpegMagic(jpeg)) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
            if (!PhotoRules.boundsOk(o.outWidth, o.outHeight)) return null;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = PhotoRules.sampleSize(o.outWidth, o.outHeight, targetPx);
            Bitmap b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o2);
            if (b == null) return null;
            int orientation;
            try {
                orientation = new ExifInterface(new ByteArrayInputStream(jpeg)).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            } catch (Exception e) {
                orientation = ExifInterface.ORIENTATION_NORMAL;
            }
            return applyOrientation(FamilyStore.scaleToFit(b, targetPx), orientation);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    /** FACE_UPLOAD: centre-cropped square, FACE_PX, q85. */
    static byte[] face(Bitmap b) {
        int side = Math.min(b.getWidth(), b.getHeight());
        Bitmap square = Bitmap.createBitmap(b, (b.getWidth() - side) / 2, (b.getHeight() - side) / 2, side, side);
        Bitmap scaled = Bitmap.createScaledBitmap(square, PhotoRules.FACE_PX, PhotoRules.FACE_PX, true);
        return jpeg(scaled, PhotoRules.FACE_QUALITY);
    }

    /** BOX_UPLOAD: long edge at most BOX_MAX_PX, q85. */
    static byte[] box(Bitmap b) {
        return jpeg(FamilyStore.scaleToFit(b, PhotoRules.BOX_MAX_PX), PhotoRules.BOX_QUALITY);
    }

    /** ALBUM_UPLOAD: long edge at most ALBUM_MAX_PX, the quality ladder; null when still too big. */
    static byte[] album(Bitmap b) {
        Bitmap scaled = FamilyStore.scaleToFit(b, PhotoRules.ALBUM_MAX_PX);
        byte[] out = null;
        for (int q : PhotoRules.ALBUM_QUALITIES) {
            out = jpeg(scaled, q);
            if (out.length <= PhotoRules.ALBUM_TARGET_BYTES) return out;
        }
        return out != null && out.length <= PhotoRules.MAX_FILE_BYTES ? out : null;
    }

    /** The bytes of one kind (face, box or album); null when an album photo stays too big. */
    static byte[] forKind(String kind, Bitmap b) {
        if (PhotoRules.KIND_CONTACTS.equals(kind)) return face(b);
        if (PhotoRules.KIND_REMINDERS.equals(kind)) return box(b);
        return album(b);
    }

    /** TOO_BIG once: the same picture again at LOW_QUALITY. null when it cannot be read. */
    static byte[] lowerQuality(byte[] jpeg) {
        try {
            Bitmap b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            return b == null ? null : jpeg(b, PhotoRules.LOW_QUALITY);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    static byte[] jpeg(Bitmap b, int quality) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, quality, out);
        return out.toByteArray();
    }

    /** BLANK on a 48 px sample (the same rule as her phone). */
    static boolean isBlank(Bitmap bmp) {
        int px = PhotoRules.BLANK_SAMPLE_PX;
        Bitmap small = Bitmap.createScaledBitmap(bmp, px, px, true);
        int[] argb = new int[px * px];
        small.getPixels(argb, 0, px, 0, 0, px, px);
        if (small != bmp) small.recycle();
        return PhotoRules.looksBlank(argb);
    }

    /** A THUMB_PX thumbnail of JPEG bytes (checked like any download); null when rejected. */
    static Bitmap thumb(byte[] jpeg) {
        Bitmap b = decodeDownloaded(jpeg, PhotoRules.THUMB_PX);
        return b == null ? null : FamilyStore.scaleToFit(b, PhotoRules.THUMB_PX);
    }
}
