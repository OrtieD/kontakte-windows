package de.ortie.kontakte;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.KeyStore;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Kontaktdaten, tägliche Sicherungen und iCloud-Zugang im privaten App-Speicher. */
final class Store {
    private static final String KEY_ALIAS = "icloud";
    private static final int KEEP_BACKUPS = 14;

    private final File data, backups, icloud, log;

    Store(Context c) {
        File dir = c.getFilesDir();
        data = new File(dir, "contacts.json");
        backups = new File(dir, "backups");
        icloud = new File(dir, "icloud.json");
        log = new File(dir, "log.txt");
        if (log.length() > 1_000_000) log.delete();
    }

    private static String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /** Erst vollständig in eine Nebendatei schreiben, dann ersetzen: ein Abbruch zerstört nie die alten Daten. */
    private static void writeAtomic(File f, String text) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    String load() throws IOException {
        if (!data.exists()) return "null";
        String text = read(data);
        try {
            new JSONObject(text);
            return text;
        } catch (Exception e) {
            Files.copy(data.toPath(), new File(data.getPath() + ".defekt-" + System.currentTimeMillis()).toPath());
            return "null";
        }
    }

    void save(String json) throws IOException {
        writeAtomic(data, json);
        String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        File target = new File(backups, "contacts-" + day + ".json");
        if (target.exists()) return;
        backups.mkdirs();
        writeAtomic(target, json);
        String[] all = backupNames();
        for (int i = 0; i < all.length - KEEP_BACKUPS; i++) new File(backups, all[i]).delete();
    }

    String[] backupNames() {
        String[] n = backups.list((d, name) -> name.matches("contacts-\\d{4}-\\d\\d-\\d\\d\\.json"));
        if (n == null) return new String[0];
        Arrays.sort(n);
        return n;
    }

    String readBackup(String name) throws IOException {
        if (!Arrays.asList(backupNames()).contains(name)) throw new IOException("Sicherung nicht gefunden");
        return read(new File(backups, name));
    }

    synchronized void log(String msg) {
        try (FileWriter w = new FileWriter(log, true)) {
            w.write("[" + new Date() + "] " + msg + "\n");
        } catch (IOException ignored) {
        }
    }

    // ---------- iCloud-Zugang: Passwort mit einem Schlüssel aus dem Android-Keystore verschlüsselt ----------

    static final class Account {
        final String appleId, pass, book;

        Account(String appleId, String pass, String book) {
            this.appleId = appleId;
            this.pass = pass;
            this.book = book;
        }
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) return (SecretKey) ks.getKey(KEY_ALIAS, null);
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return g.generateKey();
    }

    void saveAccount(Account a) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] enc = c.doFinal(a.pass.getBytes(StandardCharsets.UTF_8));
        writeAtomic(icloud, new JSONObject()
                .put("appleId", a.appleId)
                .put("book", a.book)
                .put("iv", Base64.encodeToString(c.getIV(), Base64.NO_WRAP))
                .put("pass", Base64.encodeToString(enc, Base64.NO_WRAP))
                .toString());
    }

    Account loadAccount() {
        if (!icloud.exists()) return null;
        try {
            JSONObject o = new JSONObject(read(icloud));
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(o.getString("iv"), Base64.NO_WRAP)));
            String pass = new String(c.doFinal(Base64.decode(o.getString("pass"), Base64.NO_WRAP)), StandardCharsets.UTF_8);
            return new Account(o.getString("appleId"), pass, o.getString("book"));
        } catch (Exception e) {
            log("iCloud-Zugang nicht lesbar: " + e);
            return null;
        }
    }

    void deleteAccount() {
        icloud.delete();
    }
}
