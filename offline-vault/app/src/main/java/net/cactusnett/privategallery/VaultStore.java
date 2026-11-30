package net.cactusnett.privategallery;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Local-only JPEG vault. No plaintext files or thumbnails are written to disk. */
final class VaultStore {
    private static final int ITERATIONS = 240_000;
    private static final int SALT_SIZE = 16;
    private static final int IV_SIZE = 12;
    private static final int MAX_IMAGE_BYTES = 20 * 1024 * 1024;
    private static final byte[] CHECK = "cactus-private-gallery-v1".getBytes(StandardCharsets.UTF_8);
    private final Context context;
    private final File directory;
    private final File header;
    private final SecureRandom random = new SecureRandom();
    private SecretKey key;

    VaultStore(Context context) {
        this.context = context.getApplicationContext();
        directory = new File(context.getFilesDir(), "vault");
        header = new File(context.getFilesDir(), "vault.key");
        if (!directory.exists() && !directory.mkdirs()) throw new IllegalStateException("Vault directory unavailable");
    }

    boolean isInitialized() { return header.exists(); }
    boolean isUnlocked() { return key != null; }

    private SecretKey derive(char[] password, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, 256);
        try {
            return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded(), "AES");
        } finally { spec.clearPassword(); }
    }

    void create(char[] password) throws Exception {
        if (isInitialized()) throw new IllegalStateException("Already initialized");
        if (password.length < 10) throw new IllegalArgumentException("Password needs at least 10 characters");
        byte[] salt = new byte[SALT_SIZE];
        random.nextBytes(salt);
        SecretKey candidate = derive(password, salt);
        byte[] iv = new byte[IV_SIZE];
        random.nextBytes(iv);
        byte[] check = cipher(Cipher.ENCRYPT_MODE, candidate, iv).doFinal(CHECK);
        File temp = new File(context.getFilesDir(), "vault.key.tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(salt); out.write(iv); out.write(check); out.getFD().sync();
            }
            if (!temp.renameTo(header)) throw new IOException("Could not save vault header");
            key = candidate;
        } finally { if (temp.exists()) temp.delete(); }
    }

    boolean unlock(char[] password) throws Exception {
        byte[] data = Files.readAllBytes(header.toPath());
        if (data.length < SALT_SIZE + IV_SIZE + 16) throw new IOException("Invalid vault header");
        SecretKey candidate = derive(password, Arrays.copyOfRange(data, 0, SALT_SIZE));
        try {
            byte[] plain = cipher(Cipher.DECRYPT_MODE, candidate,
                    Arrays.copyOfRange(data, SALT_SIZE, SALT_SIZE + IV_SIZE))
                    .doFinal(data, SALT_SIZE + IV_SIZE, data.length - SALT_SIZE - IV_SIZE);
            if (!Arrays.equals(plain, CHECK)) return false;
            key = candidate;
            return true;
        } catch (AEADBadTagException wrongPassword) { return false; }
    }

    void lock() { key = null; }

    private Cipher cipher(int mode, SecretKey secret, byte[] iv) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, secret, new GCMParameterSpec(128, iv));
        return c;
    }

    List<String> list() {
        if (!isUnlocked()) throw new IllegalStateException("Locked");
        List<String> names = new ArrayList<>();
        File[] files = directory.listFiles();
        if (files != null) for (File file : files) {
            String name = file.getName();
            if (name.matches("[0-9a-f-]{36}\\.enc")) names.add(name);
        }
        Collections.sort(names);
        return names;
    }

    private File named(String id) {
        if (!id.matches("[0-9a-f-]{36}\\.enc")) throw new IllegalArgumentException("Bad image ID");
        return new File(directory, id);
    }

    void importJpeg(Uri uri) throws Exception {
        if (!isUnlocked()) throw new IllegalStateException("Locked");
        byte[] iv = new byte[IV_SIZE]; random.nextBytes(iv);
        File temp = new File(directory, UUID.randomUUID() + ".tmp");
        File finalFile = new File(directory, UUID.randomUUID() + ".enc");
        try {
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Cannot open image");
                // Validate the JPEG signature; do not trust the MIME type supplied by the picker.
                if (in.read() != 0xff || in.read() != 0xd8 || in.read() != 0xff)
                    throw new IOException("Only JPEG images are supported");
            }
            // Reopen the selected document, so the entire JPEG including its signature is encrypted.
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 FileOutputStream raw = new FileOutputStream(temp)) {
                if (in == null) throw new IOException("Cannot reopen image");
                raw.write(iv);
                CipherOutputStream encrypted = new CipherOutputStream(raw, cipher(Cipher.ENCRYPT_MODE, key, iv));
                byte[] buf = new byte[16 * 1024]; int read; long count = 0;
                while ((read = in.read(buf)) != -1) {
                    count += read;
                    if (count > MAX_IMAGE_BYTES) throw new IOException("Image exceeds 20 MB");
                    encrypted.write(buf, 0, read);
                }
                encrypted.flush(); encrypted.close();
            }
            if (!temp.renameTo(finalFile)) throw new IOException("Could not save encrypted image");
        } finally { if (temp.exists()) temp.delete(); }
    }

    private byte[] decrypt(String id) throws Exception {
        if (!isUnlocked()) throw new IllegalStateException("Locked");
        try (FileInputStream raw = new FileInputStream(named(id))) {
            byte[] iv = new byte[IV_SIZE];
            if (raw.read(iv) != IV_SIZE) throw new IOException("Invalid image header");
            try (CipherInputStream decrypted = new CipherInputStream(raw, cipher(Cipher.DECRYPT_MODE, key, iv));
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[16 * 1024]; int n;
                while ((n = decrypted.read(buf)) != -1) {
                    if (out.size() + n > MAX_IMAGE_BYTES) throw new IOException("Image exceeds 20 MB");
                    out.write(buf, 0, n);
                }
                return out.toByteArray(); // Authentication tag is checked before returning.
            }
        }
    }

    Bitmap image(String id) throws Exception { return image(id, 2048); }

    Bitmap image(String id, int maxDimension) throws Exception {
        byte[] bytes = decrypt(id);
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            options.inSampleSize = 1;
            while (options.outWidth / options.inSampleSize > maxDimension ||
                   options.outHeight / options.inSampleSize > maxDimension) options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            if (bitmap == null) throw new IOException("Invalid image");
            return bitmap;
        } finally { Arrays.fill(bytes, (byte) 0); }
    }

    void exportJpeg(String id, Uri destination) throws Exception {
        byte[] bytes = decrypt(id);
        try (OutputStream out = context.getContentResolver().openOutputStream(destination, "wt")) {
            if (out == null) throw new IOException("Cannot write destination");
            out.write(bytes);
        } finally { Arrays.fill(bytes, (byte) 0); }
    }

    void delete(String id) throws IOException {
        if (!isUnlocked()) throw new IllegalStateException("Locked");
        if (!named(id).delete()) throw new IOException("Cannot delete image");
    }
}
