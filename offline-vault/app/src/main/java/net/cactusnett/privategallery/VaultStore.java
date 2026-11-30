package net.cactusnett.privategallery;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.media.MediaMetadataRetriever;
import java.io.ByteArrayInputStream;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.security.KeyStore;
import javax.crypto.KeyGenerator;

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
    private static final long MAX_VIDEO_BYTES = 500L * 1024 * 1024;
    private static final int THUMBNAIL_BYTES = 500 * 1024;
    private static final int MAX_IMAGE_BYTES = 20 * 1024 * 1024;
    private static final byte[] CHECK = "cactus-private-gallery-v1".getBytes(StandardCharsets.UTF_8);
    private static final byte[] PIN_HEADER = "PIN2".getBytes(StandardCharsets.US_ASCII);
    private static final String PEPPER_ALIAS = "net.cactusnett.privategallery.vault.pepper.v2";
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
        clearPlayback();
    }

    boolean isInitialized() { return header.exists(); }
    boolean isUnlocked() { return key != null; }
    boolean isPinVault() throws IOException {
        if (!header.exists()) return true;
        try (FileInputStream in = new FileInputStream(header)) {
            byte[] marker = new byte[PIN_HEADER.length];
            return in.read(marker) == marker.length && Arrays.equals(marker, PIN_HEADER);
        }
    }

    /** Keystore-protected random pepper makes a copied PIN vault harder to attack offline.
     * The Keystore key is device/app-install bound: uninstalling or resetting the device
     * makes this vault permanently unreadable. This is not a backup/recovery mechanism. */
    private byte[] pepper(boolean create) throws Exception {
        File pepperFile = new File(context.getFilesDir(), "vault.pepper");
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(PEPPER_ALIAS)) {
            if (!create || pepperFile.exists()) throw new IOException("Device key is missing; vault cannot be recovered");
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(PEPPER_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true).build());
            generator.generateKey();
        }
        SecretKey deviceKey = (SecretKey) store.getKey(PEPPER_ALIAS, null);
        if (!pepperFile.exists()) {
            if (!create) throw new IOException("Device secret missing; vault cannot be recovered");
            byte[] secret = new byte[32]; random.nextBytes(secret);
            Cipher encryptor = Cipher.getInstance("AES/GCM/NoPadding");
            encryptor.init(Cipher.ENCRYPT_MODE, deviceKey); // Android Keystore must generate its own IV.
            byte[] iv = encryptor.getIV();
            byte[] encrypted = encryptor.doFinal(secret);
            try (FileOutputStream out = new FileOutputStream(pepperFile)) {
                out.write(iv); out.write(encrypted); out.getFD().sync();
            }
            Arrays.fill(secret, (byte) 0);
        }
        byte[] data = Files.readAllBytes(pepperFile.toPath());
        if (data.length < IV_SIZE + 16) throw new IOException("Invalid device secret");
        return cipher(Cipher.DECRYPT_MODE, deviceKey, Arrays.copyOfRange(data, 0, IV_SIZE))
                .doFinal(data, IV_SIZE, data.length - IV_SIZE);
    }

    private SecretKey derivePin(char[] pin, byte[] salt, boolean create) throws Exception {
        byte[] secret = pepper(create);
        byte[] combined = new byte[salt.length + secret.length];
        System.arraycopy(salt, 0, combined, 0, salt.length);
        System.arraycopy(secret, 0, combined, salt.length, secret.length);
        try { return derive(pin, combined); }
        finally { Arrays.fill(secret, (byte) 0); Arrays.fill(combined, (byte) 0); }
    }

    private SecretKey derive(char[] password, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, 256);
        try {
            return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded(), "AES");
        } finally { spec.clearPassword(); }
    }

    void create(char[] password) throws Exception {
        if (isInitialized()) throw new IllegalStateException("Already initialized");
        if (password.length != 4 || !new String(password).matches("[0-9]{4}"))
            throw new IllegalArgumentException("PIN must be exactly four digits");
        byte[] salt = new byte[SALT_SIZE];
        random.nextBytes(salt);
        SecretKey candidate = derivePin(password, salt, true);
        byte[] iv = new byte[IV_SIZE];
        random.nextBytes(iv);
        byte[] check = cipher(Cipher.ENCRYPT_MODE, candidate, iv).doFinal(CHECK);
        File temp = new File(context.getFilesDir(), "vault.key.tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(PIN_HEADER); out.write(salt); out.write(iv); out.write(check); out.getFD().sync();
            }
            if (!temp.renameTo(header)) throw new IOException("Could not save vault header");
            key = candidate;
        } finally { if (temp.exists()) temp.delete(); }
    }

    boolean unlock(char[] password) throws Exception {
        byte[] data = Files.readAllBytes(header.toPath());
        boolean pinVault = isPinVault();
        int start = pinVault ? PIN_HEADER.length : 0;
        if (data.length < start + SALT_SIZE + IV_SIZE + 16) throw new IOException("Invalid vault header");
        if (pinVault && (password.length != 4 || !new String(password).matches("[0-9]{4}"))) return false;
        byte[] salt = Arrays.copyOfRange(data, start, start + SALT_SIZE);
        SecretKey candidate = pinVault ? derivePin(password, salt, false) : derive(password, salt);
        try {
            byte[] plain = cipher(Cipher.DECRYPT_MODE, candidate,
                    Arrays.copyOfRange(data, start + SALT_SIZE, start + SALT_SIZE + IV_SIZE))
                    .doFinal(data, start + SALT_SIZE + IV_SIZE, data.length - start - SALT_SIZE - IV_SIZE);
            if (!Arrays.equals(plain, CHECK)) return false;
            key = candidate;
            return true;
        } catch (AEADBadTagException wrongPassword) { return false; }
    }

    void lock() { clearPlayback(); key = null; }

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

    private File albumDirectory(String album) {
        if (album == null || album.isEmpty()) return directory;
        if (!album.matches("album-[0-9a-f-]{36}")) throw new IllegalArgumentException("Bad album ID");
        File folder = new File(directory, album);
        if (!folder.isDirectory()) throw new IllegalArgumentException("Album missing");
        return folder;
    }

    List<String> albums() {
        if (!isUnlocked()) throw new IllegalStateException("Locked");
        List<String> result = new ArrayList<>();
        File[] files = directory.listFiles();
        if (files != null) for (File file : files)
            if (file.isDirectory() && file.getName().matches("album-[0-9a-f-]{36}")) result.add(file.getName());
        Collections.sort(result);
        return result;
    }

    private void writeEncrypted(File file, byte[] bytes) throws Exception {
        byte[] iv = new byte[IV_SIZE]; random.nextBytes(iv);
        File temp = new File(file.getParentFile(), UUID.randomUUID() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(iv); out.write(cipher(Cipher.ENCRYPT_MODE, key, iv).doFinal(bytes)); out.getFD().sync();
            }
            if (!temp.renameTo(file)) throw new IOException("Cannot save encrypted metadata");
        } finally { if (temp.exists()) temp.delete(); }
    }

    String createAlbum(String title) throws Exception {
        if (!isUnlocked()) throw new IllegalStateException("Locked");
        title = title.trim();
        if (title.isEmpty() || title.length() > 48) throw new IllegalArgumentException("Album name must have 1–48 characters");
        String id = "album-" + UUID.randomUUID();
        File folder = new File(directory, id);
        if (!folder.mkdir()) throw new IOException("Cannot create album");
        try { writeEncrypted(new File(folder, "name.enc"), title.getBytes(StandardCharsets.UTF_8)); }
        catch (Exception e) { folder.delete(); throw e; }
        return id;
    }

    String albumName(String album) throws Exception {
        if (album == null || album.isEmpty()) return "همهٔ فایل‌ها";
        File file = new File(albumDirectory(album), "name.enc");
        byte[] bytes = Files.readAllBytes(file.toPath());
        if (bytes.length < IV_SIZE + 16 || bytes.length > 256) throw new IOException("Invalid album name");
        return new String(cipher(Cipher.DECRYPT_MODE, key, Arrays.copyOf(bytes, IV_SIZE))
                .doFinal(bytes, IV_SIZE, bytes.length - IV_SIZE), StandardCharsets.UTF_8);
    }

    List<String> list(String album, boolean videos) {
        if (!isUnlocked()) throw new IllegalStateException("Locked");
        List<String> names = new ArrayList<>();
        File[] files = albumDirectory(album).listFiles();
        if (files != null) for (File file : files) {
            String name = file.getName();
            if (name.matches("[0-9a-f-]{36}\\." + (videos ? "vid" : "enc"))) names.add(name);
        }
        Collections.sort(names);
        return names;
    }

    private File mediaFile(String album, String id) {
        if (!id.matches("[0-9a-f-]{36}\\.(enc|vid)")) throw new IllegalArgumentException("Bad media ID");
        return new File(albumDirectory(album), id);
    }

    void move(String sourceAlbum, String id, String targetAlbum) throws IOException {
        if (!isUnlocked()) throw new IllegalStateException("Locked");
        File source = mediaFile(sourceAlbum, id);
        File target = mediaFile(targetAlbum, id);
        if (target.exists() || !source.renameTo(target)) throw new IOException("Could not move media");
        if (id.endsWith(".vid")) {
            File thumb = thumbnailFile(sourceAlbum, id);
            if (thumb.exists() && !thumb.renameTo(thumbnailFile(targetAlbum, id))) {
                target.renameTo(source); // roll back the media move
                throw new IOException("Could not move video preview");
            }
        }
    }

    void importPhoto(Uri uri, String album) throws Exception { importMedia(uri, album, false); }

    void importVideo(Uri uri, String album) throws Exception {
        String id = importMedia(uri, album, true);
        try {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(context, uri);
                Bitmap frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (frame != null) {
                    Bitmap scaled = Bitmap.createScaledBitmap(frame, Math.min(360, frame.getWidth()),
                            Math.max(1, Math.min(360, frame.getWidth()) * frame.getHeight() / Math.max(1, frame.getWidth())), true);
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    scaled.compress(Bitmap.CompressFormat.JPEG, 75, out);
                    byte[] bytes = out.toByteArray();
                    if (bytes.length <= THUMBNAIL_BYTES) writeEncrypted(thumbnailFile(album, id), bytes);
                    scaled.recycle(); if (scaled != frame) frame.recycle();
                }
            } finally { retriever.release(); }
        } catch (Exception ignored) { /* Video remains importable when provider cannot supply a frame. */ }
    }

    private File thumbnailFile(String album, String id) {
        if (!id.matches("[0-9a-f-]{36}\\.vid")) throw new IllegalArgumentException("Bad video ID");
        return new File(albumDirectory(album), id + ".thumb");
    }

    Bitmap videoThumbnail(String album, String id) throws Exception {
        if (!isUnlocked()) throw new IllegalStateException("Locked");
        byte[] bytes = Files.readAllBytes(thumbnailFile(album, id).toPath());
        if (bytes.length < IV_SIZE + 16 || bytes.length > THUMBNAIL_BYTES + 64) throw new IOException("Invalid preview");
        byte[] plain = cipher(Cipher.DECRYPT_MODE, key, Arrays.copyOf(bytes, IV_SIZE))
                .doFinal(bytes, IV_SIZE, bytes.length - IV_SIZE);
        try { return BitmapFactory.decodeByteArray(plain, 0, plain.length); }
        finally { Arrays.fill(plain, (byte) 0); }
    }

    private String importMedia(Uri uri, String album, boolean video) throws Exception {
        if (!isUnlocked()) throw new IllegalStateException("Locked");
        File folder = albumDirectory(album);
        byte[] iv = new byte[IV_SIZE]; random.nextBytes(iv);
        File temp = new File(folder, UUID.randomUUID() + ".tmp");
        File output = new File(folder, UUID.randomUUID() + (video ? ".vid" : ".enc"));
        try {
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 FileOutputStream raw = new FileOutputStream(temp)) {
                if (in == null) throw new IOException("Cannot open media");
                byte[] signature = new byte[12];
                int n = in.read(signature);
                if (video) {
                    if (n < 12 || signature[4] != 'f' || signature[5] != 't' ||
                            signature[6] != 'y' || signature[7] != 'p')
                        throw new IOException("Only MP4 video is supported");
                } else if (n < 3 || (signature[0] & 255) != 255 ||
                        (signature[1] & 255) != 216 || (signature[2] & 255) != 255)
                    throw new IOException("Only JPEG images are supported");
                raw.write(iv);
                try (CipherOutputStream encrypted = new CipherOutputStream(raw, cipher(Cipher.ENCRYPT_MODE, key, iv))) {
                    encrypted.write(signature, 0, n);
                    byte[] buf = new byte[32768]; long count = n; int read;
                    while ((read = in.read(buf)) != -1) {
                        count += read;
                        if (count > (video ? MAX_VIDEO_BYTES : MAX_IMAGE_BYTES)) throw new IOException("Media too large");
                        encrypted.write(buf, 0, read);
                    }
                }
            }
            if (!temp.renameTo(output)) throw new IOException("Cannot save media");
            return output.getName();
        } finally { if (temp.exists()) temp.delete(); }
    }

    // Playback needs a seekable file. The temporary plaintext MP4 is in private no-backup
    // storage only while playing; callers must delete it on lock, stop and destroy.
    File prepareVideo(String album, String id) throws Exception {
        if (!isUnlocked() || !id.endsWith(".vid")) throw new IllegalStateException("Locked");
        File source = mediaFile(album, id);
        File temp = new File(context.getNoBackupFilesDir(), "playback.mp4");
        temp.delete();
        try (FileInputStream raw = new FileInputStream(source)) {
            byte[] iv = new byte[IV_SIZE];
            if (raw.read(iv) != IV_SIZE) throw new IOException("Invalid video header");
            try (CipherInputStream decrypted = new CipherInputStream(raw, cipher(Cipher.DECRYPT_MODE, key, iv));
                 FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buf = new byte[32768]; long count = 0; int n;
                while ((n = decrypted.read(buf)) != -1) {
                    count += n;
                    if (count > MAX_VIDEO_BYTES) throw new IOException("Video too large");
                    out.write(buf, 0, n);
                }
                out.getFD().sync();
            }
            return temp;
        } catch (Exception e) { temp.delete(); throw e; }
    }

    void clearPlayback() { new File(context.getNoBackupFilesDir(), "playback.mp4").delete(); }

    void exportMedia(String album, String id, Uri target) throws Exception {
        if (!isUnlocked()) throw new IllegalStateException("Locked");
        try (FileInputStream raw = new FileInputStream(mediaFile(album, id))) {
            byte[] iv = new byte[IV_SIZE];
            if (raw.read(iv) != IV_SIZE) throw new IOException("Invalid media header");
            // Authenticate into a private temp file before writing any unencrypted bytes to target.
            File temp = new File(context.getNoBackupFilesDir(), "export.tmp");
            try {
                try (CipherInputStream input = new CipherInputStream(raw, cipher(Cipher.DECRYPT_MODE, key, iv));
                     FileOutputStream out = new FileOutputStream(temp)) {
                    byte[] buf = new byte[32768]; long count = 0; int n;
                    while ((n = input.read(buf)) != -1) {
                        count += n;
                        if (count > (id.endsWith(".vid") ? MAX_VIDEO_BYTES : MAX_IMAGE_BYTES)) throw new IOException("Media too large");
                        out.write(buf, 0, n);
                    }
                }
                try (InputStream input = new FileInputStream(temp);
                     OutputStream out = context.getContentResolver().openOutputStream(target, "wt")) {
                    if (out == null) throw new IOException("Cannot export");
                    byte[] buf = new byte[32768]; int n;
                    while ((n = input.read(buf)) != -1) out.write(buf, 0, n);
                }
            } finally { temp.delete(); }
        }
    }

    void deleteMedia(String album, String id) throws IOException {
        if (!isUnlocked() || !mediaFile(album, id).delete()) throw new IOException("Cannot delete media");
        if (id.endsWith(".vid")) thumbnailFile(album, id).delete();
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

    private byte[] decrypt(String id) throws Exception { return decrypt(null, id); }

    private byte[] decrypt(String album, String id) throws Exception {
        if (!isUnlocked()) throw new IllegalStateException("Locked");
        try (FileInputStream raw = new FileInputStream(mediaFile(album, id))) {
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

    Bitmap image(String id, int maxDimension) throws Exception { return image(null, id, maxDimension); }

    Bitmap image(String album, String id, int maxDimension) throws Exception {
        byte[] bytes = decrypt(album, id);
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
