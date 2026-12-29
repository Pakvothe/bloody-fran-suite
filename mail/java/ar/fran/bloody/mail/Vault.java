package ar.fran.bloody.mail;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * App passwords, encrypted with a key that cannot leave this phone, in the folder that is never backed up. Nothing
 * here logs, and no exception carries the password.
 */
final class Vault {
    private static final String STORE = "AndroidKeyStore", ALIAS = "passwords", MODE = "AES/GCM/NoPadding";

    private Vault() {}

    private static synchronized SecretKey key() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        SecretKey key = (SecretKey) store.getKey(ALIAS, null);
        if (key != null) return key;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return g.generateKey();
    }

    private static File file(Context c, long account) {
        return new File(c.getNoBackupFilesDir(), "p" + account);
    }

    static void put(Context c, long account, String password) throws IOException {
        try {
            Cipher cipher = Cipher.getInstance(MODE);
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV(), sealed = cipher.doFinal(password.getBytes(StandardCharsets.UTF_8));
            File f = file(c, account), tmp = new File(f.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(iv.length);
                out.write(iv);
                out.write(sealed);
                out.getFD().sync();
            }
            if (!tmp.renameTo(f)) throw new IOException("Cannot save");
        } catch (GeneralSecurityException e) {
            throw new IOException("Keystore", e);
        }
    }

    /** Null when there is none or it cannot be read any more; the person then types it again. */
    static String get(Context c, long account) {
        File f = file(c, account);
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] all = new byte[(int) f.length()];
            new java.io.DataInputStream(in).readFully(all);
            int n = all[0];
            Cipher cipher = Cipher.getInstance(MODE);
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 1, n));
            return new String(cipher.doFinal(all, 1 + n, all.length - 1 - n), StandardCharsets.UTF_8);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            return null;
        }
    }

    static void forget(Context c, long account) {
        file(c, account).delete();
    }
}
