package ar.fran.bloody.messages;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Bundle;
import android.telephony.SmsManager;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/** Pictures made small enough for the network, one at a time and never decoded at full size. */
final class Photos {
    private static final int BIGGEST = 1 << 20, RETRY = 300_000;

    private Photos() {}

    /** The most an MMS can weigh on this SIM: what the carrier says, and never over 1 MB, as carriers are optimistic. */
    static int limit(Context c, int sub) {
        try {
            Bundle config = Sims.manager(c, sub).getCarrierConfigValues();
            int max = config == null ? 0 : config.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE);
            return max > 0 ? Math.min(max, BIGGEST) : BIGGEST;
        } catch (RuntimeException e) {
            return BIGGEST;
        }
    }

    /** An attachment as a part of at most {@code max} bytes. Pictures are shrunk; anything else has to fit. */
    static Mms.Item item(Context c, Uri uri, String name, int max) throws IOException {
        String type = c.getContentResolver().getType(uri);
        if (type == null) type = "application/octet-stream";
        if (type.startsWith("image/")) {
            // A small GIF goes as it is, so it keeps moving.
            if (type.equals("image/gif") && size(c, uri) <= max) {
                return new Mms.Item(type, name + ".gif", Mms.bytes(c, uri, max));
            }
            return new Mms.Item("image/jpeg", name + ".jpg", jpeg(c, uri, max));
        }
        String end = type.endsWith("vcard") ? ".vcf" : type.startsWith("audio/") ? ".amr" : type.startsWith("video/") ? ".3gp" : ".bin";
        return new Mms.Item(type, name + end, Mms.bytes(c, uri, max));
    }

    private static long size(Context c, Uri uri) {
        try (android.content.res.AssetFileDescriptor f = c.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            return f == null || f.getLength() < 0 ? Long.MAX_VALUE : f.getLength();
        } catch (IOException | RuntimeException e) {
            return Long.MAX_VALUE;
        }
    }

    /** A bitmap no bigger than {@code side}, turned as the camera says. */
    static Bitmap decode(Context c, Uri uri, int side) throws IOException {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getContentResolver(), uri), (d, info, source) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            if (Math.max(w, h) > side) {
                float scale = side / (float) Math.max(w, h);
                d.setTargetSize(Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)));
            }
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            d.setMemorySizePolicy(ImageDecoder.MEMORY_POLICY_LOW_RAM);
        });
    }

    private static byte[] jpeg(Context c, Uri uri, int max) throws IOException {
        for (int side = 1600; side >= 160; side = side * 3 / 4) {
            Bitmap b = decode(c, uri, side);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int quality = 85; quality >= 55; quality -= 15) {
                out.reset();
                b.compress(Bitmap.CompressFormat.JPEG, quality, out);
                if (out.size() <= max) break;
            }
            b.recycle();
            if (out.size() <= max) return out.toByteArray();
        }
        throw new IOException("too big");
    }

    /** Makes the pictures of a stored message smaller, for a second try. */
    static void shrinkParts(Context c, long mms) {
        try (android.database.Cursor q = Store.query(c, Store.PARTS, new String[]{"_id"},
                "mid=" + mms + " AND ct='image/jpeg'", null, null)) {
            if (q == null) return;
            int share = RETRY / Math.max(1, q.getCount());
            while (q.moveToNext()) {
                Uri part = Uri.withAppendedPath(Store.PARTS, q.getString(0));
                try {
                    byte[] small = jpeg(c, part, share);
                    try (OutputStream out = c.getContentResolver().openOutputStream(part, "wt")) {
                        out.write(small);
                    }
                } catch (IOException | RuntimeException e) {
                    Log.w("messages", "shrink", e);
                }
            }
        }
    }
}
