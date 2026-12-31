package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.util.AtomicFile;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Arrays;
import java.util.Properties;
import java.util.Set;
import java.util.Collections;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import top.niunaijun.blackbox.core.GmsCore;
import top.niunaijun.blackbox.core.CloneNetworkIdentityStore;
import top.niunaijun.blackbox.utils.Slog;

/**
 * Provides stable, clone-scoped identifiers without exposing host hardware IDs.
 * Android IDs, new-clone telephony IDs, and the legacy derivation seed live in no-backup storage.
 */
public final class VirtualDeviceIdentity {
    private static final String TAG = "VirtualDeviceIdentity";
    private static final String SEED_FILE_NAME = "virtual-device-identity.seed";
    private static final String LOCK_FILE_NAME = "virtual-device-identity.lock";
    private static final String ANDROID_ID_LOCK_FILE_NAME = "virtual-android-id.lock";
    private static final String TELEPHONY_ID_LOCK_FILE_NAME = "virtual-telephony-id.lock";
    private static final String ANDROID_ID_FILE_PREFIX = "virtual-android-id-";
    // v2 files are only written by clone creation; legacy clones keep their old HMAC IDs.
    private static final String TELEPHONY_ID_FILE_PREFIX = "virtual-telephony-id-v2-";
    private static final String PREVIOUS_TELEPHONY_ID_FILE_PREFIX = "virtual-telephony-id-";
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final int SEED_LENGTH_BYTES = 32;
    private static final int ANDROID_ID_LENGTH = 16;

    private static final Object SEED_LOCK = new Object();
    private static final Object ANDROID_ID_LOCK = new Object();
    private static final Object TELEPHONY_ID_LOCK = new Object();
    private static volatile byte[] sSeed;
    private static final ConcurrentHashMap<String, String> sAndroidIds = new ConcurrentHashMap<>();

    private VirtualDeviceIdentity() {
    }

    public static String getAndroidId(Context context, String packageName, int userId) {
        return getOrCreateAndroidId(context, packageName,
                identityUserId(packageName, userId), false, true);
    }

    /** Returns a stable clone-scoped serial number, unless Build Props supplies one. */
    public static String getSerial(Context context, String packageName, int userId) {
        byte[] digest = derive(context, packageName, userId, "serial");
        return digest == null ? null : uniqueSerial(context, packageName, userId,
                toHex(digest, 6).toUpperCase(java.util.Locale.ROOT));
    }

    // Profile templates may be applied to several users in a single batch. Reserve
    // their serials in the same namespace as the automatic Build.SERIAL fallback.
    public static String uniqueSerial(Context context, String pkg, int user, String requested) {
        if (requested == null || requested.isEmpty()) return null;
        synchronized (ANDROID_ID_LOCK) {
            try {
                File dir = context.getNoBackupFilesDir();
                if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) return null;
                String owner = androidIdFile(dir, pkg, user).getName() + ":";
                try (RandomAccessFile lock = new RandomAccessFile(new File(dir, ANDROID_ID_LOCK_FILE_NAME), "rw");
                     FileLock ignored = lock.getChannel().lock()) {
                    IdRegistry registry = new IdRegistry(dir, "virtual-serial-claims");
                    String key = owner + requested;
                    String saved = registry.entries.getProperty(key);
                    if (saved != null) return saved;
                    Set<String> taken = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                    for (String other : registry.entries.stringPropertyNames()) {
                        String value = registry.entries.getProperty(other);
                        if (!other.startsWith(owner)) taken.add(value);
                        else if (value.equals(requested)) return value;
                    }
                    String result = requested;
                    if (taken.contains(result)) {
                        SecureRandom random = new SecureRandom();
                        byte[] bytes = new byte[requested.length() == 12 ? 6 : 8];
                        do {
                            random.nextBytes(bytes);
                            result = toHex(bytes, bytes.length).toUpperCase(java.util.Locale.ROOT);
                        } while (taken.contains(result));
                    }
                    registry.entries.setProperty(key, result);
                    registry.dirty = true;
                    registry.save();
                    return result;
                }
            } catch (IOException | GeneralSecurityException | SecurityException | IllegalArgumentException
                    | java.nio.channels.OverlappingFileLockException error) {
                Slog.w(TAG, "Could not reserve clone serial: " + error.getClass().getSimpleName());
                return null;
            }
        }
    }

    /** Creates a fresh random Android ID at clone creation, replacing any stale value. */
    public static String createAndroidId(Context context, String packageName, int userId) {
        if (GmsCore.usesSharedRuntimeData(packageName)) {
            return getAndroidId(context, packageName, GmsCore.GOOGLE_RUNTIME_USER_ID);
        }
        return getOrCreateAndroidId(context, packageName, userId, true, false);
    }

    private static int identityUserId(String packageName, int userId) {
        return GmsCore.usesSharedRuntimeData(packageName)
                ? GmsCore.GOOGLE_RUNTIME_USER_ID : userId;
    }

    private static String getOrCreateAndroidId(
            Context context, String packageName, int userId,
            boolean forceRandom, boolean preserveLegacyValue) {
        if (context == null || packageName == null || packageName.isEmpty() || userId < 0) {
            return null;
        }
        String identityScope = androidIdIdentityScope(context, packageName);
        String cloneKey = identityScope + ":" + userId;
        synchronized (ANDROID_ID_LOCK) {
            String cached = sAndroidIds.get(cloneKey);
            if (!forceRandom && cached != null) return cached;
            if (forceRandom) sAndroidIds.remove(cloneKey);
            String generatedOrStored = readOrCreateAndroidId(
                    context, packageName, identityScope, userId, forceRandom, preserveLegacyValue);
            if (generatedOrStored != null) sAndroidIds.put(cloneKey, generatedOrStored);
            return generatedOrStored;
        }
    }

    /** Removes the generated value after its virtual user is deleted. */
    public static boolean deleteAndroidId(Context context, String packageName, int userId) {
        if (context == null || packageName == null || packageName.isEmpty() || userId < 0) {
            return false;
        }
        if (GmsCore.usesSharedRuntimeData(packageName)
                && userId != GmsCore.GOOGLE_RUNTIME_USER_ID) {
            return true;
        }
        userId = identityUserId(packageName, userId);
        String identityScope = androidIdIdentityScope(context, packageName);
        String cloneKey = identityScope + ":" + userId;
        synchronized (ANDROID_ID_LOCK) {
            sAndroidIds.remove(cloneKey);
            try {
                File directory = context.getNoBackupFilesDir();
                if (directory == null || !directory.exists()) return true;
                File lockPath = new File(directory, ANDROID_ID_LOCK_FILE_NAME);
                File androidIdPath = androidIdFile(directory, identityScope, userId);
                try (RandomAccessFile lockFile = new RandomAccessFile(lockPath, "rw")) {
                    FileChannel channel = lockFile.getChannel();
                    try (FileLock ignored = channel.lock()) {
                        new AtomicFile(androidIdPath).delete();
                        // Remove the pre-signer-scoped value for this package too, so a
                        // deleted virtual user cannot restore it on a later lookup.
                        new AtomicFile(androidIdFile(directory, packageName, userId)).delete();
                        IdRegistry serials = new IdRegistry(directory, "virtual-serial-claims");
                        serials.release(androidIdFile(directory, packageName, userId).getName() + ":");
                        serials.save();
                    }
                }
                return true;
            } catch (IOException | SecurityException | GeneralSecurityException
                    | java.nio.channels.OverlappingFileLockException error) {
                Slog.w(TAG, "Could not remove a clone Android ID: "
                        + error.getClass().getSimpleName());
                return false;
            }
        }
    }

    private static String readOrCreateAndroidId(
            Context context, String packageName, String identityScope, int userId,
            boolean forceRandom, boolean preserveLegacyValue) {
        try {
            File directory = context.getNoBackupFilesDir();
            if (directory == null || (!directory.exists() && !directory.mkdirs())) {
                Slog.w(TAG, "Could not open private Android ID storage");
                return null;
            }

            File lockPath = new File(directory, ANDROID_ID_LOCK_FILE_NAME);
            File androidIdPath = androidIdFile(directory, identityScope, userId);
            try (RandomAccessFile lockFile = new RandomAccessFile(lockPath, "rw")) {
                FileChannel channel = lockFile.getChannel();
                try (FileLock ignored = channel.lock()) {
                    AtomicFile atomicFile = new AtomicFile(androidIdPath);
                    File legacyPath = androidIdFile(directory, packageName, userId);
                    Set<String> taken = otherAndroidIds(directory, androidIdPath, legacyPath);
                    if (!forceRandom) {
                        String existing = readAndroidId(atomicFile);
                        if (isAndroidId(existing) && !taken.contains(existing)) return existing;

                        // Preserve IDs written by older builds. When packages share a
                        // signer, the first existing package ID becomes their common ID.
                        if (!legacyPath.equals(androidIdPath)) {
                            String legacy = readAndroidId(new AtomicFile(legacyPath));
                            if (isAndroidId(legacy) && !taken.contains(legacy)) {
                                writeAndroidId(atomicFile, legacy);
                                return legacy;
                            }
                        }
                    }

                    String generated = null;
                    if (preserveLegacyValue) {
                        byte[] legacyDigest = derive(context, packageName, userId, "android_id");
                        if (legacyDigest != null) {
                            generated = toHex(legacyDigest, ANDROID_ID_LENGTH / 2);
                        }
                    }
                    if (generated == null || taken.contains(generated)) {
                        byte[] randomBytes = new byte[ANDROID_ID_LENGTH / 2];
                        SecureRandom random = new SecureRandom();
                        do {
                            random.nextBytes(randomBytes);
                            generated = toHex(randomBytes, randomBytes.length);
                        } while (taken.contains(generated));
                    }
                    writeAndroidId(atomicFile, generated);
                    return generated;
                }
            }
        } catch (IOException | SecurityException | GeneralSecurityException
                | java.nio.channels.OverlappingFileLockException error) {
            Slog.w(TAG, "Could not create a clone Android ID: "
                    + error.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * Android IDs are scoped to the signing identity and Android user, not the
     * package name. The virtual user ID keeps each clone isolated; using the
     * signer lets GMS, GSF, and sibling Google apps agree on that clone identity.
     */
    private static String androidIdIdentityScope(Context context, String packageName) {
        try {
            PackageManager packageManager = context.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
            PackageInfo packageInfo = packageManager.getPackageInfo(packageName, flags);
            Signature[] signers;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    && packageInfo.signingInfo != null) {
                signers = packageInfo.signingInfo.getApkContentsSigners();
                if (signers == null || signers.length == 0) {
                    signers = packageInfo.signingInfo.getSigningCertificateHistory();
                }
            } else {
                signers = packageInfo.signatures;
            }
            if (signers == null || signers.length == 0) {
                return "package:" + packageName;
            }

            String[] fingerprints = new String[signers.length];
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (int index = 0; index < signers.length; index++) {
                fingerprints[index] = toHex(digest.digest(signers[index].toByteArray()), 32);
            }
            Arrays.sort(fingerprints);
            digest.reset();
            for (String fingerprint : fingerprints) {
                digest.update(fingerprint.getBytes(StandardCharsets.US_ASCII));
                digest.update((byte) 0);
            }
            return "signer:" + toHex(digest.digest(), 32);
        } catch (PackageManager.NameNotFoundException | GeneralSecurityException
                | RuntimeException error) {
            Slog.w(TAG, "Could not read Android ID signing scope for " + packageName
                    + "; keeping package scope");
            return "package:" + packageName;
        }
    }

    private static void writeAndroidId(AtomicFile atomicFile, String androidId) throws IOException {
        FileOutputStream output = atomicFile.startWrite();
        try {
            output.write(androidId.getBytes(StandardCharsets.US_ASCII));
            atomicFile.finishWrite(output);
        } catch (IOException error) {
            atomicFile.failWrite(output);
            throw error;
        }
    }

    private static String readAndroidId(AtomicFile atomicFile) throws IOException {
        try (FileInputStream input = atomicFile.openRead()) {
            byte[] value = new byte[ANDROID_ID_LENGTH];
            int offset = 0;
            while (offset < value.length) {
                int count = input.read(value, offset, value.length - offset);
                if (count < 0) return null;
                offset += count;
            }
            if (input.read() != -1) return null;
            String androidId = new String(value, StandardCharsets.US_ASCII);
            return isAndroidId(androidId) ? androidId : null;
        } catch (FileNotFoundException missing) {
            return null;
        }
    }

    // Called only under the Android ID file lock, including during legacy migration.
    private static Set<String> otherAndroidIds(File directory, File own, File legacy) throws IOException {
        String[] names = directory.list();
        if (names == null) throw new IOException("Cannot enumerate clone IDs");
        Set<String> used = new java.util.HashSet<>();
        for (String name : names) {
            if (!name.startsWith(ANDROID_ID_FILE_PREFIX)) continue;
            if (name.endsWith(".bak")) name = name.substring(0, name.length() - 4);
            if (name.length() != ANDROID_ID_FILE_PREFIX.length() + 64) continue;
            File path = new File(directory, name);
            if (path.equals(own) || path.equals(legacy)) continue;
            String value = readAndroidId(new AtomicFile(path));
            if (isAndroidId(value)) used.add(value);
        }
        return used;
    }

    private static boolean isAndroidId(String value) {
        if (value == null || value.length() != ANDROID_ID_LENGTH) return false;
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (!((character >= '0' && character <= '9')
                    || (character >= 'a' && character <= 'f'))) return false;
        }
        return true;
    }

    private static File androidIdFile(File directory, String packageName, int userId)
            throws GeneralSecurityException {
        byte[] key = (packageName + "\u0000" + userId).getBytes(StandardCharsets.UTF_8);
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(key);
        return new File(directory, ANDROID_ID_FILE_PREFIX + toHex(digest, digest.length));
    }

    /**
     * Returns a stable pseudonym in a format suitable for the requested
     * telephony identifier. Callers must first let Android enforce access and
     * availability by invoking the underlying telephony service.
     */
    public static String getTelephonyId(
            Context context,
            String packageName,
            int userId,
            String identifierKind
    ) {
        if ("imei".equals(identifierKind) || "device_id".equals(identifierKind)
                || "imsi".equals(identifierKind)) {
            TelephonyIds ids = readTelephonyIds(context, packageName, userId);
            if (ids != null) {
                boolean subscriber = "imsi".equals(identifierKind);
                return reserveId(context, packageName, userId, subscriber ? "imsi" : "imei",
                        subscriber ? ids.imsi : ids.imei, 1, !subscriber);
            }
        }

        byte[] digest = derive(context, packageName, userId, identifierKind);
        if (digest == null) return null;

        if ("meid".equals(identifierKind)) {
            return toHex(digest, 7).toUpperCase(java.util.Locale.ROOT);
        }

        String digits = toDigits(digest, 15);
        if ("imei".equals(identifierKind) || "device_id".equals(identifierKind)) {
            return reserveId(context, packageName, userId, identifierKind,
                    withLuhnCheckDigit(digits.substring(0, 14)), 1, true);
        }
        if ("imsi".equals(identifierKind)) {
            return reserveId(context, packageName, userId, "imsi", digits, 1, false);
        }
        return digits;
    }

    /** Returns a stable synthetic IMSI whose MCC/MNC matches a selected SIM profile. */
    public static String getProfileImsi(
            Context context, String packageName, int userId, String operatorCode) {
        if (!isValidPlmn(operatorCode)) return null;
        int suffixLength = 15 - operatorCode.length();
        byte[] digest = derive(context, packageName, userId, "sim_profile_imsi_" + operatorCode);
        if (digest == null) return null;
        return reserveId(context, packageName, userId, "imsi:" + operatorCode,
                operatorCode + toDigits(digest, suffixLength), operatorCode.length(), false);
    }

    /** Returns a stable synthetic 20-digit ICCID for a selected SIM profile. */
    public static String getProfileIccid(
            Context context, String packageName, int userId, String operatorCode) {
        if (!isValidPlmn(operatorCode)) return null;
        String prefix = "89" + operatorCode;
        int bodyLength = 19;
        int suffixLength = bodyLength - prefix.length();
        byte[] digest = derive(context, packageName, userId, "sim_profile_iccid_" + operatorCode);
        if (digest == null || suffixLength <= 0) return null;
        return reserveId(context, packageName, userId, "iccid:" + operatorCode,
                withLuhnCheckDigit(prefix + toDigits(digest, suffixLength)), prefix.length(), true);
    }

    // The same process and file locks protect creation, legacy reads and deletion.
    // Each key identifies one clone and slot. All slots share the same value space.
    private static final class IdRegistry {
        final AtomicFile file;
        final Properties entries = new Properties();
        boolean dirty;

        IdRegistry(File directory) throws IOException {
            this(directory, "virtual-telephony-claims");
        }

        IdRegistry(File directory, String name) throws IOException {
            File path = new File(directory, name);
            file = new AtomicFile(path);
            try (FileInputStream input = file.openRead()) {
                entries.load(input);
            } catch (FileNotFoundException missing) {
                if (path.exists() || new File(path + ".bak").exists()) throw missing;
            }
        }

        String claim(String key, String candidate, int fixed, boolean checked, Set<String> excluded)
                throws IOException {
            String saved = entries.getProperty(key);
            if (saved != null && !excluded.contains(saved)) return saved;
            // Walk distinct suffixes, retaining leading zeros and the original prefix.
            int end = candidate.length() - (checked ? 1 : 0);
            char[] body = candidate.substring(0, end).toCharArray();
            for (int i = 0; i <= entries.size() + excluded.size(); i++) {
                if (!entries.containsValue(candidate) && !excluded.contains(candidate)) {
                    entries.setProperty(key, candidate);
                    dirty = true;
                    return candidate;
                }
                for (int j = end - 1; j >= fixed; j--) {
                    if (body[j] != '9') {
                        body[j]++;
                        break;
                    }
                    body[j] = '0';
                }
                candidate = checked ? withLuhnCheckDigit(new String(body)) : new String(body);
            }
            throw new IOException("No unused telephony identifier");
        }

        void release(String owner) {
            for (String key : entries.stringPropertyNames()) {
                if (key.startsWith(owner)) {
                    entries.remove(key);
                    dirty = true;
                }
            }
        }

        void save() throws IOException {
            if (!dirty) return;
            FileOutputStream out = file.startWrite();
            try {
                entries.store(out, null);
            } catch (IOException error) {
                file.failWrite(out);
                throw error;
            }
            file.finishWrite(out);
            try (FileInputStream input = file.openRead()) {
                Properties persisted = new Properties();
                persisted.load(input);
                if (!entries.equals(persisted)) throw new IOException("Identifier commit failed");
            }
        }
    }

    private static String reserveId(Context context, String pkg, int user, String slot,
                                    String candidate, int fixed, boolean checked) {
        synchronized (TELEPHONY_ID_LOCK) {
            try {
                File dir = context.getNoBackupFilesDir();
                if (dir == null) return null;
                String owner = telephonyIdFile(dir, pkg, user, TELEPHONY_ID_FILE_PREFIX).getName() + ":";
                try (RandomAccessFile lock = new RandomAccessFile(new File(dir, TELEPHONY_ID_LOCK_FILE_NAME), "rw");
                     FileLock ignored = lock.getChannel().lock()) {
                    IdRegistry registry = new IdRegistry(dir);
                    Set<String> excluded = slot.startsWith("iccid:")
                            ? CloneNetworkIdentityStore.configuredIccids(context) : Collections.emptySet();
                    String value = registry.claim(owner + slot, candidate, fixed, checked, excluded);
                    registry.save();
                    return value;
                }
            } catch (IOException | GeneralSecurityException | SecurityException | IllegalArgumentException
                    | java.nio.channels.OverlappingFileLockException error) {
                Slog.w(TAG, "Could not reserve a clone identifier: " + error.getClass().getSimpleName());
                return null;
            }
        }
    }

    /** Returns a stable pseudorandom phone number for one copy and selected country. */
    public static String getProfilePhoneNumber(
            Context context, String packageName, int userId, String countryIso) {
        if (countryIso == null || context == null || userId < 0 || packageName == null) return null;
        String normalizedCountry = countryIso.trim().toLowerCase(java.util.Locale.ROOT);
        return CloneNetworkIdentityStore.availablePhoneNumber(context, packageName, userId,
                normalizedCountry, attempt -> {
                    String kind = "sim_profile_phone_" + normalizedCountry;
                    // Attempt zero preserves the original v1.1.6 sequence.
                    if (attempt != 0) kind += ":" + attempt;
                    return formatPhoneNumber(normalizedCountry, derive(context, packageName, userId, kind));
                });
    }

    private static String formatPhoneNumber(String normalizedCountry, byte[] digest) {
        if (digest == null) return null;

        // Representative international mobile formats for the SIM picker, checked against
        // libphonenumber 9.0.46. X is a generated digit. Shared plans may also cover fixed lines.
        switch (normalizedCountry) {
            case "ad": return mobileNumber(digest, "376", "3XXXXX", "6XXXXX");
            case "ae": return mobileNumber(digest, "971", "50XXXXXXX", "54XXXXXXX", "56XXXXXXX");
            case "af": return mobileNumber(digest, "93", "70XXXXXXX", "79XXXXXXX");
            case "ag": return mobileNumber(digest, "1", "268464XXXX");
            case "ai": return mobileNumber(digest, "1", "264235XXXX");
            case "al": return mobileNumber(digest, "355", "672XXXXXX", "682XXXXXX", "69XXXXXXX");
            case "am": return mobileNumber(digest, "374", "77XXXXXX", "93XXXXXX");
            case "ao": return mobileNumber(digest, "244", "92XXXXXXX", "93XXXXXXX");
            case "ar": return mobileNumber(digest, "54", "9112XXXXXXX", "9113XXXXXXX", "9114XXXXXXX", "9115XXXXXXX", "9116XXXXXXX", "9117XXXXXXX", "9118XXXXXXX", "93514XXXXXX", "93414XXXXXX");
            case "as": return mobileNumber(digest, "1", "684733XXXX");
            case "at": return mobileNumber(digest, "43", "664XXXXXX", "676XXXXXX");
            case "au": return mobileNumber(digest, "61", "40XXXXXXX", "41XXXXXXX", "42XXXXXXX", "43XXXXXXX", "46XXXXXXX");
            case "aw": return mobileNumber(digest, "297", "56XXXXX");
            case "ax": return mobileNumber(digest, "358", "41XXXXXXX", "40XXXXXXX");
            case "az": return mobileNumber(digest, "994", "40XXXXXXX", "50XXXXXXX");
            case "ba": return mobileNumber(digest, "387", "61XXXXXX", "62XXXXXX");
            case "bb": return mobileNumber(digest, "1", "246250XXXX");
            case "bd": return mobileNumber(digest, "880", "17XXXXXXXX", "13XXXXXXXX");
            case "be": return mobileNumber(digest, "32", "470XXXXXX", "475XXXXXX");
            case "bf": return mobileNumber(digest, "226", "70XXXXXX");
            case "bg": return mobileNumber(digest, "359", "88XXXXXXX", "89XXXXXXX");
            case "bh": return mobileNumber(digest, "973", "36XXXXXX");
            case "bi": return mobileNumber(digest, "257", "79XXXXXX");
            case "bj": return mobileNumber(digest, "229", "0195XXXXXX");
            case "bl": return mobileNumber(digest, "590", "69000XXXX");
            case "bm": return mobileNumber(digest, "1", "441370XXXX");
            case "bn": return mobileNumber(digest, "673", "71XXXXX");
            case "bo": return mobileNumber(digest, "591", "71XXXXXX");
            case "bq": return mobileNumber(digest, "599", "78XXXXX");
            case "br": return mobileNumber(digest, "55", "119XXXXXXXX", "219XXXXXXXX", "319XXXXXXXX", "419XXXXXXXX", "519XXXXXXXX", "619XXXXXXXX", "719XXXXXXXX", "819XXXXXXXX");
            case "bs": return mobileNumber(digest, "1", "242359XXXX");
            case "bt": return mobileNumber(digest, "975", "17XXXXXX");
            case "bw": return mobileNumber(digest, "267", "71XXXXXX");
            case "by": return mobileNumber(digest, "375", "291XXXXXX", "293XXXXXX", "33XXXXXXX", "44XXXXXXX");
            case "bz": return mobileNumber(digest, "501", "62XXXXX");
            case "ca": return mobileNumber(digest, "1", "416XXXXXXX", "604XXXXXXX", "514XXXXXXX", "403XXXXXXX", "613XXXXXXX", "647XXXXXXX");
            case "cd": return mobileNumber(digest, "243", "99XXXXXXX", "81XXXXXXX");
            case "cf": return mobileNumber(digest, "236", "70XXXXXX");
            case "cg": return mobileNumber(digest, "242", "06XXXXXXX");
            case "ch": return mobileNumber(digest, "41", "76XXXXXXX", "77XXXXXXX", "78XXXXXXX", "79XXXXXXX");
            case "ci": return mobileNumber(digest, "225", "01XXXXXXXX", "05XXXXXXXX", "07XXXXXXXX");
            case "ck": return mobileNumber(digest, "682", "71XXX");
            case "cl": return mobileNumber(digest, "56", "92XXXXXXX", "94XXXXXXX", "95XXXXXXX", "98XXXXXXX");
            case "cm": return mobileNumber(digest, "237", "67XXXXXXX");
            case "cn": return mobileNumber(digest, "86", "135XXXXXXXX", "136XXXXXXXX", "137XXXXXXXX", "138XXXXXXXX", "139XXXXXXXX", "150XXXXXXXX", "158XXXXXXXX", "188XXXXXXXX");
            case "co": return mobileNumber(digest, "57", "310XXXXXXX", "311XXXXXXX", "312XXXXXXX", "313XXXXXXX", "320XXXXXXX", "321XXXXXXX");
            case "cr": return mobileNumber(digest, "506", "83XXXXXX");
            case "cu": return mobileNumber(digest, "53", "5XXXXXXX");
            case "cv": return mobileNumber(digest, "238", "99XXXXX");
            case "cw": return mobileNumber(digest, "599", "951XXXXX");
            case "cx": return mobileNumber(digest, "61", "41XXXXXXX", "42XXXXXXX");
            case "cy": return mobileNumber(digest, "357", "96XXXXXX", "99XXXXXX");
            case "cz": return mobileNumber(digest, "420", "601XXXXXX", "602XXXXXX");
            case "de": return mobileNumber(digest, "49", "160XXXXXXX", "170XXXXXXX", "171XXXXXXX", "175XXXXXXX", "1512XXXXXXX");
            case "dj": return mobileNumber(digest, "253", "778XXXXX");
            case "dk": return mobileNumber(digest, "45", "26XXXXXX", "27XXXXXX", "28XXXXXX");
            case "dm": return mobileNumber(digest, "1", "767225XXXX");
            case "do": return mobileNumber(digest, "1", "809XXXXXXX", "829XXXXXXX", "849XXXXXXX");
            case "dz": return mobileNumber(digest, "213", "65XXXXXXX", "66XXXXXXX", "67XXXXXXX");
            case "ec": return mobileNumber(digest, "593", "99XXXXXXX", "98XXXXXXX");
            case "ee": return mobileNumber(digest, "372", "51XXXXXX");
            case "eg": return mobileNumber(digest, "20", "10XXXXXXXX");
            case "eh": return mobileNumber(digest, "212", "65XXXXXXX");
            case "er": return mobileNumber(digest, "291", "71XXXXX");
            case "es": return mobileNumber(digest, "34", "6XXXXXXXX", "71XXXXXXX", "72XXXXXXX", "73XXXXXXX", "74XXXXXXX");
            case "et": return mobileNumber(digest, "251", "91XXXXXXX", "92XXXXXXX", "93XXXXXXX");
            case "fi": return mobileNumber(digest, "358", "40XXXXXXX", "41XXXXXXX", "50XXXXXXX");
            case "fj": return mobileNumber(digest, "679", "70XXXXX");
            case "fk": return mobileNumber(digest, "500", "5XXXX");
            case "fm": return mobileNumber(digest, "691", "3501XXX", "3502XXX", "3503XXX");
            case "fo": return mobileNumber(digest, "298", "21XXXX");
            case "fr": return mobileNumber(digest, "33", "60XXXXXXX", "61XXXXXXX", "62XXXXXXX", "64XXXXXXX", "65XXXXXXX", "66XXXXXXX", "67XXXXXXX", "68XXXXXXX", "76XXXXXXX", "77XXXXXXX", "78XXXXXXX");
            case "ga": return mobileNumber(digest, "241", "060XXXXX");
            case "gb": return mobileNumber(digest, "44", "71XXXXXXXX", "72XXXXXXXX", "73XXXXXXXX", "740XXXXXXX", "771XXXXXXX", "780XXXXXXX", "790XXXXXXX");
            case "gd": return mobileNumber(digest, "1", "473403XXXX");
            case "ge": return mobileNumber(digest, "995", "555XXXXXX", "599XXXXXX");
            case "gf": return mobileNumber(digest, "594", "69420XXXX");
            case "gg": return mobileNumber(digest, "44", "7781XXXXXX");
            case "gh": return mobileNumber(digest, "233", "23XXXXXXX", "24XXXXXXX");
            case "gi": return mobileNumber(digest, "350", "57XXXXXX");
            case "gl": return mobileNumber(digest, "299", "22XXXX");
            case "gm": return mobileNumber(digest, "220", "30XXXXX");
            case "gn": return mobileNumber(digest, "224", "601XXXXXX");
            case "gp": return mobileNumber(digest, "590", "69000XXXX");
            case "gq": return mobileNumber(digest, "240", "222XXXXXX");
            case "gr": return mobileNumber(digest, "30", "691XXXXXXX", "694XXXXXXX");
            case "gt": return mobileNumber(digest, "502", "51XXXXXX");
            case "gu": return mobileNumber(digest, "1", "671300XXXX");
            case "gw": return mobileNumber(digest, "245", "955XXXXXX");
            case "gy": return mobileNumber(digest, "592", "609XXXX");
            case "hk": return mobileNumber(digest, "852", "512XXXXX", "912XXXXX");
            case "hn": return mobileNumber(digest, "504", "91XXXXXX");
            case "hr": return mobileNumber(digest, "385", "92XXXXXXX");
            case "ht": return mobileNumber(digest, "509", "34XXXXXX");
            case "hu": return mobileNumber(digest, "36", "20XXXXXXX", "30XXXXXXX", "70XXXXXXX");
            case "id": return mobileNumber(digest, "62", "812XXXXXXX", "813XXXXXXX", "821XXXXXXX", "822XXXXXXX", "852XXXXXXX");
            case "ie": return mobileNumber(digest, "353", "85XXXXXXX", "86XXXXXXX", "87XXXXXXX");
            case "il": return mobileNumber(digest, "972", "502XXXXXX", "523XXXXXX", "544XXXXXX");
            case "im": return mobileNumber(digest, "44", "7924XXXXXX");
            case "in": return mobileNumber(digest, "91", "981XXXXXXX", "982XXXXXXX", "987XXXXXXX", "912XXXXXXX", "812XXXXXXX", "701XXXXXXX");
            case "iq": return mobileNumber(digest, "964", "791XXXXXXX");
            case "ir": return mobileNumber(digest, "98", "912XXXXXXX", "913XXXXXXX", "914XXXXXXX");
            case "is": return mobileNumber(digest, "354", "69XXXXX");
            case "it": return mobileNumber(digest, "39", "331XXXXXXX", "333XXXXXXX", "334XXXXXXX", "335XXXXXXX", "338XXXXXXX", "339XXXXXXX");
            case "je": return mobileNumber(digest, "44", "77977XXXXX");
            case "jm": return mobileNumber(digest, "1", "876210XXXX");
            case "jo": return mobileNumber(digest, "962", "79XXXXXXX");
            case "jp": return mobileNumber(digest, "81", "70XXXXXXXX", "80XXXXXXXX", "90XXXXXXXX");
            case "ke": return mobileNumber(digest, "254", "71XXXXXXX", "72XXXXXXX");
            case "kg": return mobileNumber(digest, "996", "700XXXXXX");
            case "kh": return mobileNumber(digest, "855", "91XXXXXX");
            case "ki": return mobileNumber(digest, "686", "720XXXXX");
            case "km": return mobileNumber(digest, "269", "32XXXXX");
            case "kn": return mobileNumber(digest, "1", "869765XXXX");
            case "kp": return mobileNumber(digest, "850", "192XXXXXXX");
            case "kr": return mobileNumber(digest, "82", "102XXXXXXX", "103XXXXXXX", "104XXXXXXX", "106XXXXXXX", "107XXXXXXX", "108XXXXXXX", "109XXXXXXX");
            case "kw": return mobileNumber(digest, "965", "50XXXXXX");
            case "ky": return mobileNumber(digest, "1", "345323XXXX");
            case "kz": return mobileNumber(digest, "7", "771XXXXXXX", "701XXXXXXX", "777XXXXXXX");
            case "la": return mobileNumber(digest, "856", "2023XXXXXX");
            case "lb": return mobileNumber(digest, "961", "71XXXXXX");
            case "lc": return mobileNumber(digest, "1", "758284XXXX");
            case "li": return mobileNumber(digest, "423", "660XXXXXX");
            case "lk": return mobileNumber(digest, "94", "71XXXXXXX", "77XXXXXXX");
            case "lr": return mobileNumber(digest, "231", "77XXXXXXX");
            case "ls": return mobileNumber(digest, "266", "50XXXXXX");
            case "lt": return mobileNumber(digest, "370", "61XXXXXX");
            case "lu": return mobileNumber(digest, "352", "628XXXXXX");
            case "lv": return mobileNumber(digest, "371", "21XXXXXX");
            case "ly": return mobileNumber(digest, "218", "91XXXXXXX");
            case "ma": return mobileNumber(digest, "212", "65XXXXXXX", "66XXXXXXX");
            case "mc": return mobileNumber(digest, "377", "6XXXXXXXX");
            case "md": return mobileNumber(digest, "373", "62XXXXXX");
            case "me": return mobileNumber(digest, "382", "60XXXXXX");
            case "mf": return mobileNumber(digest, "590", "69000XXXX");
            case "mg": return mobileNumber(digest, "261", "32XXXXXXX");
            case "mh": return mobileNumber(digest, "692", "235XXXX");
            case "mk": return mobileNumber(digest, "389", "72XXXXXX");
            case "ml": return mobileNumber(digest, "223", "65XXXXXX");
            case "mm": return mobileNumber(digest, "95", "921XXXXX", "922XXXXX", "923XXXXX");
            case "mn": return mobileNumber(digest, "976", "88XXXXXX");
            case "mo": return mobileNumber(digest, "853", "62XXXXXX", "63XXXXXX", "65XXXXXX");
            case "mp": return mobileNumber(digest, "1", "670234XXXX");
            case "mq": return mobileNumber(digest, "596", "69620XXXX");
            case "mr": return mobileNumber(digest, "222", "22XXXXXX");
            case "ms": return mobileNumber(digest, "1", "664492XXXX");
            case "mt": return mobileNumber(digest, "356", "92XXXXXX", "99XXXXXX");
            case "mu": return mobileNumber(digest, "230", "525XXXXX");
            case "mv": return mobileNumber(digest, "960", "77XXXXX");
            case "mw": return mobileNumber(digest, "265", "99XXXXXXX");
            case "mx": return mobileNumber(digest, "52", "55XXXXXXXX", "33XXXXXXXX", "81XXXXXXXX", "222XXXXXXX");
            case "my": return mobileNumber(digest, "60", "12XXXXXXX", "16XXXXXXX", "19XXXXXXX", "112XXXXXXX", "113XXXXXXX");
            case "mz": return mobileNumber(digest, "258", "82XXXXXXX");
            case "na": return mobileNumber(digest, "264", "81XXXXXXX");
            case "nc": return mobileNumber(digest, "687", "75XXXX");
            case "ne": return mobileNumber(digest, "227", "93XXXXXX");
            case "nf": return mobileNumber(digest, "672", "38XXXX");
            case "ng": return mobileNumber(digest, "234", "803XXXXXXX", "806XXXXXXX", "813XXXXXXX", "816XXXXXXX", "903XXXXXXX");
            case "ni": return mobileNumber(digest, "505", "81XXXXXX");
            case "nl": return mobileNumber(digest, "31", "61XXXXXXX", "62XXXXXXX", "63XXXXXXX", "64XXXXXXX", "65XXXXXXX", "68XXXXXXX");
            case "no": return mobileNumber(digest, "47", "40XXXXXX");
            case "np": return mobileNumber(digest, "977", "984XXXXXXX", "985XXXXXXX");
            case "nr": return mobileNumber(digest, "674", "555XXXX");
            case "nu": return mobileNumber(digest, "683", "8884XXX");
            case "nz": return mobileNumber(digest, "64", "21XXXXXXX");
            case "om": return mobileNumber(digest, "968", "92XXXXXX");
            case "pa": return mobileNumber(digest, "507", "61XXXXXX");
            case "pe": return mobileNumber(digest, "51", "91XXXXXXX", "98XXXXXXX");
            case "pf": return mobileNumber(digest, "689", "87XXXXXX");
            case "pg": return mobileNumber(digest, "675", "70XXXXXX");
            case "ph": return mobileNumber(digest, "63", "905XXXXXXX", "906XXXXXXX", "915XXXXXXX", "916XXXXXXX", "917XXXXXXX", "926XXXXXXX", "927XXXXXXX", "935XXXXXXX", "936XXXXXXX");
            case "pk": return mobileNumber(digest, "92", "300XXXXXXX", "301XXXXXXX", "302XXXXXXX", "303XXXXXXX", "304XXXXXXX");
            case "pl": return mobileNumber(digest, "48", "50XXXXXXX", "51XXXXXXX", "57XXXXXXX", "60XXXXXXX");
            case "pm": return mobileNumber(digest, "508", "55XXXX");
            case "pr": return mobileNumber(digest, "1", "787XXXXXXX", "939XXXXXXX");
            case "ps": return mobileNumber(digest, "970", "59XXXXXXX");
            case "pt": return mobileNumber(digest, "351", "91XXXXXXX", "93XXXXXXX", "96XXXXXXX");
            case "pw": return mobileNumber(digest, "680", "620XXXX");
            case "py": return mobileNumber(digest, "595", "961XXXXXX");
            case "qa": return mobileNumber(digest, "974", "33XXXXXX");
            case "re": return mobileNumber(digest, "262", "692XXXXXX");
            case "ro": return mobileNumber(digest, "40", "72XXXXXXX", "73XXXXXXX", "74XXXXXXX");
            case "rs": return mobileNumber(digest, "381", "60XXXXXXX", "64XXXXXXX");
            case "ru": return mobileNumber(digest, "7", "910XXXXXXX", "911XXXXXXX", "912XXXXXXX", "913XXXXXXX", "916XXXXXXX", "917XXXXXXX");
            case "rw": return mobileNumber(digest, "250", "72XXXXXXX", "78XXXXXXX");
            case "sa": return mobileNumber(digest, "966", "50XXXXXXX", "53XXXXXXX", "55XXXXXXX");
            case "sb": return mobileNumber(digest, "677", "74XXXXX");
            case "sc": return mobileNumber(digest, "248", "251XXXX");
            case "sd": return mobileNumber(digest, "249", "91XXXXXXX");
            case "se": return mobileNumber(digest, "46", "70XXXXXXX", "73XXXXXXX");
            case "sg": {
                // Preserve previous Singapore outputs except the excluded 800 and 99 ranges.
                String digits = toDigits(digest, 8);
                String suffix = digits.substring(1);
                if ((digest[0] & 1) == 0) {
                    return "+658" + (suffix.startsWith("00") ? "01" + suffix.substring(2) : suffix);
                }
                return "+659" + (suffix.startsWith("9") ? "8" + suffix.substring(1) : suffix);
            }
            case "sh": return mobileNumber(digest, "290", "51XXX");
            case "si": return mobileNumber(digest, "386", "31XXXXXX");
            case "sj": return mobileNumber(digest, "47", "41XXXXXX");
            case "sk": return mobileNumber(digest, "421", "912XXXXXX");
            case "sl": return mobileNumber(digest, "232", "25XXXXXX");
            case "sm": return mobileNumber(digest, "378", "66XXXXXX");
            case "sn": return mobileNumber(digest, "221", "70XXXXXXX", "77XXXXXXX");
            case "so": return mobileNumber(digest, "252", "71XXXXXX");
            case "sr": return mobileNumber(digest, "597", "74XXXXX");
            case "ss": return mobileNumber(digest, "211", "97XXXXXXX");
            case "st": return mobileNumber(digest, "239", "98XXXXX");
            case "sv": return mobileNumber(digest, "503", "70XXXXXX");
            case "sx": return mobileNumber(digest, "1", "721520XXXX");
            case "sy": return mobileNumber(digest, "963", "944XXXXXX");
            case "sz": return mobileNumber(digest, "268", "76XXXXXX");
            case "tc": return mobileNumber(digest, "1", "649231XXXX");
            case "td": return mobileNumber(digest, "235", "63XXXXXX");
            case "tg": return mobileNumber(digest, "228", "90XXXXXX");
            case "th": return mobileNumber(digest, "66", "81XXXXXXX", "82XXXXXXX", "83XXXXXXX", "84XXXXXXX", "85XXXXXXX", "86XXXXXXX", "89XXXXXXX", "91XXXXXXX", "92XXXXXXX");
            case "tj": return mobileNumber(digest, "992", "91XXXXXXX");
            case "tk": return mobileNumber(digest, "690", "72XXX", "73XXX", "74XXX");
            case "tl": return mobileNumber(digest, "670", "77XXXXXX");
            case "tm": return mobileNumber(digest, "993", "66XXXXXX");
            case "tn": return mobileNumber(digest, "216", "20XXXXXX");
            case "to": return mobileNumber(digest, "676", "771XXXX");
            case "tr": return mobileNumber(digest, "90", "530XXXXXXX", "531XXXXXXX", "532XXXXXXX", "533XXXXXXX", "534XXXXXXX", "535XXXXXXX");
            case "tt": return mobileNumber(digest, "1", "868291XXXX");
            case "tv": return mobileNumber(digest, "688", "90XXXX");
            case "tw": return mobileNumber(digest, "886", "91XXXXXXX", "92XXXXXXX");
            case "tz": return mobileNumber(digest, "255", "62XXXXXXX");
            case "ua": return mobileNumber(digest, "380", "50XXXXXXX", "67XXXXXXX", "97XXXXXXX");
            case "ug": return mobileNumber(digest, "256", "71XXXXXXX", "77XXXXXXX");
            case "us": return mobileNumber(digest, "1", "202XXXXXXX", "212XXXXXXX", "305XXXXXXX", "312XXXXXXX", "415XXXXXXX", "617XXXXXXX", "718XXXXXXX", "917XXXXXXX");
            case "uy": return mobileNumber(digest, "598", "94XXXXXX");
            case "uz": return mobileNumber(digest, "998", "91XXXXXXX");
            case "va": return mobileNumber(digest, "39", "33XXXXXXXX");
            case "vc": return mobileNumber(digest, "1", "784430XXXX");
            case "ve": return mobileNumber(digest, "58", "412XXXXXXX", "414XXXXXXX");
            case "vg": return mobileNumber(digest, "1", "284300XXXX");
            case "vi": return mobileNumber(digest, "1", "340642XXXX");
            case "vn": return mobileNumber(digest, "84", "32XXXXXXX", "33XXXXXXX", "34XXXXXXX", "35XXXXXXX", "36XXXXXXX", "37XXXXXXX", "38XXXXXXX", "39XXXXXXX", "96XXXXXXX", "97XXXXXXX", "98XXXXXXX");
            case "vu": return mobileNumber(digest, "678", "59XXXXX");
            case "wf": return mobileNumber(digest, "681", "82XXXX");
            case "ws": return mobileNumber(digest, "685", "72XXXXX");
            case "xk": return mobileNumber(digest, "383", "43XXXXXX");
            case "ye": return mobileNumber(digest, "967", "71XXXXXXX");
            case "yt": return mobileNumber(digest, "262", "6392XXXXX", "6396XXXXX", "6397XXXXX");
            case "za": return mobileNumber(digest, "27", "71XXXXXXX", "72XXXXXXX", "82XXXXXXX");
            case "zm": return mobileNumber(digest, "260", "95XXXXXXX");
            case "zw": return mobileNumber(digest, "263", "71XXXXXXX");
            default: return null;
        }
    }

    private static String mobileNumber(byte[] digest, String code, String... formats) {
        // Choose the format independently of the digits in the subscriber number.
        String format = formats[(digest[digest.length - 1] & 0xff) % formats.length];
        int start = format.indexOf('X');
        String digits = toDigits(digest, format.length());
        String prefix = format.substring(0, start);
        if (code.equals("1") && start == 3) {
            // NANP exchanges begin at 2 (3 for this subset of 809), excluding N11 and 555.
            int min = prefix.equals("809") ? 3 : 2;
            int first = min + (digest[start] & 0xff) % (10 - min);
            String pair = digits.substring(start + 1, start + 3);
            if (pair.equals("11") || (first == 5 && pair.equals("55"))) pair = "12";
            return "+" + code + prefix + first + pair + digits.substring(start + 3);
        }
        if (code.equals("81")) {
            // Japanese mobile subscriber numbers exclude a leading zero.
            return "+" + code + prefix + (1 + (digest[start] & 0xff) % 9) + digits.substring(start + 1);
        }
        return "+" + code + prefix + digits.substring(start);
    }

    /** Returns a stable locally administered unicast MAC address for one virtual copy. */
    public static String getNetworkMacAddress(
            Context context,
            String packageName,
            int userId,
            String identifierKind
    ) {
        byte[] digest = derive(context, packageName, userId, identifierKind);
        if (digest == null || digest.length < 6) return "02:00:00:00:00:00";
        byte[] address = new byte[6];
        System.arraycopy(digest, 0, address, 0, address.length);
        address[0] = (byte) ((address[0] & 0xfc) | 0x02);
        char[] hex = "0123456789abcdef".toCharArray();
        StringBuilder value = new StringBuilder(17);
        for (int index = 0; index < address.length; index++) {
            if (index > 0) value.append(':');
            int unsigned = address[index] & 0xff;
            value.append(hex[unsigned >>> 4]).append(hex[unsigned & 0x0f]);
        }
        return value.toString();
    }

    /** Returns a stable randomized battery percentage for a single virtual copy. */
    public static int getBatteryLevel(Context context, String packageName, int userId) {
        return deriveSmallValue(context, packageName, userId, "battery_level", 25, 91, 65);
    }

    /** Returns a stable randomized battery temperature in tenths of a degree Celsius. */
    public static int getBatteryTemperature(Context context, String packageName, int userId) {
        return deriveSmallValue(context, packageName, userId, "battery_temperature", 250, 391, 315);
    }

    /** Returns a consistent randomized charge counter in microampere-hours. */
    public static long getBatteryChargeCounter(Context context, String packageName, int userId) {
        int level = getBatteryLevel(context, packageName, userId);
        int designCapacityMah = deriveSmallValue(
                context, packageName, userId, "battery_capacity_mah", 3200, 6401, 4500);
        return (long) level * designCapacityMah * 10L;
    }

    private static int deriveSmallValue(
            Context context, String packageName, int userId,
            String kind, int minimum, int maximumExclusive, int fallback) {
        byte[] digest = derive(context, packageName, userId, kind);
        if (digest == null || digest.length < 4 || maximumExclusive <= minimum) return fallback;
        long value = ((digest[0] & 0xffL) << 24)
                | ((digest[1] & 0xffL) << 16)
                | ((digest[2] & 0xffL) << 8)
                | (digest[3] & 0xffL);
        return minimum + (int) (value % (maximumExclusive - minimum));
    }

    /**
     * Generates fresh telephony IDs for a new clone. Older clones without a v2 record
     * continue using their original seed-derived IDs, so an app update does not rotate them.
     */
    public static boolean initializeTelephonyIds(Context context, String packageName, int userId) {
        if (context == null || packageName == null || packageName.isEmpty() || userId < 0) {
            return false;
        }
        synchronized (TELEPHONY_ID_LOCK) {
            try {
                File directory = context.getNoBackupFilesDir();
                if (directory == null || (!directory.exists() && !directory.mkdirs())) {
                    Slog.w(TAG, "Could not open private telephony ID storage");
                    return false;
                }
                File lockPath = new File(directory, TELEPHONY_ID_LOCK_FILE_NAME);
                File identityPath = telephonyIdFile(directory, packageName, userId,
                        TELEPHONY_ID_FILE_PREFIX);
                try (RandomAccessFile lockFile = new RandomAccessFile(lockPath, "rw")) {
                    FileChannel channel = lockFile.getChannel();
                    try (FileLock ignored = channel.lock()) {
                        TelephonyIds generated = generateTelephonyIds();
                        IdRegistry registry = new IdRegistry(directory);
                        String owner = identityPath.getName() + ":";
                        registry.release(owner);
                        generated = new TelephonyIds(
                                registry.claim(owner + "imei", generated.imei, 1, true, Collections.emptySet()),
                                registry.claim(owner + "imsi", generated.imsi, 1, false, Collections.emptySet()));
                        registry.save();
                        AtomicFile atomicFile = new AtomicFile(identityPath);
                        FileOutputStream output = atomicFile.startWrite();
                        try {
                            String record = generated.imei + "\n" + generated.imsi + "\n";
                            output.write(record.getBytes(StandardCharsets.US_ASCII));
                            atomicFile.finishWrite(output);
                        } catch (IOException error) {
                            atomicFile.failWrite(output);
                            throw error;
                        }
                        return true;
                    }
                }
            } catch (IOException | SecurityException | GeneralSecurityException
                    | java.nio.channels.OverlappingFileLockException error) {
                Slog.w(TAG, "Could not initialize clone telephony IDs: "
                        + error.getClass().getSimpleName());
                return false;
            }
        }
    }

    /** Removes generated telephony IDs after the virtual user is deleted. */
    public static boolean deleteTelephonyIds(Context context, String packageName, int userId) {
        if (context == null || packageName == null || packageName.isEmpty() || userId < 0) {
            return false;
        }
        synchronized (TELEPHONY_ID_LOCK) {
            try {
                File directory = context.getNoBackupFilesDir();
                if (directory == null || !directory.exists()) return true;
                File lockPath = new File(directory, TELEPHONY_ID_LOCK_FILE_NAME);
                File currentPath = telephonyIdFile(directory, packageName, userId,
                        TELEPHONY_ID_FILE_PREFIX);
                File previousPath = telephonyIdFile(directory, packageName, userId,
                        PREVIOUS_TELEPHONY_ID_FILE_PREFIX);
                try (RandomAccessFile lockFile = new RandomAccessFile(lockPath, "rw")) {
                    FileChannel channel = lockFile.getChannel();
                    try (FileLock ignored = channel.lock()) {
                        new AtomicFile(currentPath).delete();
                        new AtomicFile(previousPath).delete();
                        IdRegistry registry = new IdRegistry(directory);
                        registry.release(currentPath.getName() + ":");
                        registry.save();
                    }
                }
                return true;
            } catch (IOException | SecurityException | GeneralSecurityException
                    | java.nio.channels.OverlappingFileLockException error) {
                Slog.w(TAG, "Could not remove clone telephony IDs: "
                        + error.getClass().getSimpleName());
                return false;
            }
        }
    }

    private static TelephonyIds readTelephonyIds(Context context, String packageName, int userId) {
        if (context == null || packageName == null || packageName.isEmpty() || userId < 0) {
            return null;
        }
        synchronized (TELEPHONY_ID_LOCK) {
            try {
                File directory = context.getNoBackupFilesDir();
                if (directory == null || !directory.exists()) return null;
                File lockPath = new File(directory, TELEPHONY_ID_LOCK_FILE_NAME);
                File identityPath = telephonyIdFile(directory, packageName, userId,
                        TELEPHONY_ID_FILE_PREFIX);
                try (RandomAccessFile lockFile = new RandomAccessFile(lockPath, "rw")) {
                    FileChannel channel = lockFile.getChannel();
                    try (FileLock ignored = channel.lock()) {
                        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                                new AtomicFile(identityPath).openRead(), StandardCharsets.US_ASCII))) {
                            String imei = reader.readLine();
                            String imsi = reader.readLine();
                            if (reader.readLine() != null || !isValidImei(imei)
                                    || !isDigits(imsi, 15)) return null;
                            return new TelephonyIds(imei, imsi);
                        } catch (FileNotFoundException missing) {
                            return null;
                        }
                    }
                }
            } catch (IOException | SecurityException | GeneralSecurityException
                    | java.nio.channels.OverlappingFileLockException error) {
                Slog.w(TAG, "Could not read clone telephony IDs: "
                        + error.getClass().getSimpleName());
                return null;
            }
        }
    }

    private static TelephonyIds generateTelephonyIds() {
        SecureRandom random = new SecureRandom();
        StringBuilder imeiBody = new StringBuilder(14);
        imeiBody.append(3 + random.nextInt(7));
        for (int i = 1; i < 14; i++) imeiBody.append(random.nextInt(10));
        String imei = withLuhnCheckDigit(imeiBody.toString());

        StringBuilder imsi = new StringBuilder(15);
        imsi.append(1 + random.nextInt(8));
        for (int i = 1; i < 15; i++) imsi.append(random.nextInt(10));
        return new TelephonyIds(imei, imsi.toString());
    }

    private static boolean isValidImei(String imei) {
        if (!isDigits(imei, 15)) return false;
        int sum = 0;
        for (int i = 0; i < 14; i++) {
            int digit = imei.charAt(i) - '0';
            if ((i & 1) == 1) {
                digit *= 2;
                if (digit > 9) digit -= 9;
            }
            sum += digit;
        }
        return (10 - (sum % 10)) % 10 == imei.charAt(14) - '0';
    }

    private static boolean isDigits(String value, int expectedLength) {
        if (value == null || value.length() != expectedLength) return false;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) < '0' || value.charAt(i) > '9') return false;
        }
        return true;
    }

    private static boolean isValidPlmn(String operatorCode) {
        return operatorCode != null && operatorCode.matches("[0-9]{5,6}");
    }

    private static File telephonyIdFile(
            File directory, String packageName, int userId, String prefix)
            throws GeneralSecurityException {
        byte[] key = (packageName + "\u0000" + userId).getBytes(StandardCharsets.UTF_8);
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(key);
        return new File(directory, prefix + toHex(digest, digest.length));
    }

    private static final class TelephonyIds {
        final String imei;
        final String imsi;

        TelephonyIds(String imei, String imsi) {
            this.imei = imei;
            this.imsi = imsi;
        }
    }

    private static byte[] derive(Context context, String packageName, int userId, String kind) {
        if (context == null || packageName == null || packageName.isEmpty() || userId < 0
                || kind == null || kind.isEmpty()) {
            return null;
        }
        byte[] seed = getSeed(context);
        if (seed == null) return null;

        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(seed, HMAC_ALGORITHM));
            String input = "clony-virtual-id-v1\u0000" + packageName + "\u0000" + userId
                    + "\u0000" + kind;
            return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException error) {
            Slog.w(TAG, "Could not derive a virtual identity: " + error.getClass().getSimpleName());
            return null;
        }
    }

    private static byte[] getSeed(Context context) {
        byte[] cached = sSeed;
        if (cached != null) return cached.clone();

        synchronized (SEED_LOCK) {
            cached = sSeed;
            if (cached != null) return cached.clone();

            File directory = context.getNoBackupFilesDir();
            if (directory == null || (!directory.exists() && !directory.mkdirs())) {
                Slog.w(TAG, "Could not open private identity storage");
                return null;
            }

            File seedPath = new File(directory, SEED_FILE_NAME);
            File lockPath = new File(directory, LOCK_FILE_NAME);
            try (RandomAccessFile lockFile = new RandomAccessFile(lockPath, "rw")) {
                FileChannel channel = lockFile.getChannel();
                try (FileLock ignored = channel.lock()) {
                    AtomicFile atomicFile = new AtomicFile(seedPath);
                    byte[] existing = readSeed(atomicFile);
                    if (existing != null) {
                        sSeed = existing;
                        return existing.clone();
                    }

                    byte[] generated = new byte[SEED_LENGTH_BYTES];
                    new SecureRandom().nextBytes(generated);
                    FileOutputStream output = atomicFile.startWrite();
                    try {
                        output.write(generated);
                        atomicFile.finishWrite(output);
                    } catch (IOException error) {
                        atomicFile.failWrite(output);
                        throw error;
                    }
                    sSeed = generated;
                    return generated.clone();
                }
            } catch (IOException | SecurityException | java.nio.channels.OverlappingFileLockException error) {
                Slog.w(TAG, "Could not load the persistent identity seed: "
                        + error.getClass().getSimpleName());
                return null;
            }
        }
    }

    private static byte[] readSeed(AtomicFile atomicFile) throws IOException {
        try (FileInputStream input = atomicFile.openRead()) {
            byte[] seed = new byte[SEED_LENGTH_BYTES];
            int offset = 0;
            while (offset < seed.length) {
                int count = input.read(seed, offset, seed.length - offset);
                if (count < 0) return null;
                offset += count;
            }
            return input.read() == -1 ? seed : null;
        } catch (FileNotFoundException missing) {
            return null;
        }
    }

    private static String toHex(byte[] bytes, int byteCount) {
        char[] hex = "0123456789abcdef".toCharArray();
        StringBuilder result = new StringBuilder(byteCount * 2);
        for (int i = 0; i < byteCount; i++) {
            int value = bytes[i] & 0xff;
            result.append(hex[value >>> 4]).append(hex[value & 0x0f]);
        }
        return result.toString();
    }

    private static String toDigits(byte[] bytes, int length) {
        StringBuilder result = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            result.append((bytes[i % bytes.length] & 0xff) % 10);
        }
        return result.toString();
    }

    private static String withLuhnCheckDigit(String digitsWithoutCheck) {
        int sum = 0;
        for (int i = 0; i < digitsWithoutCheck.length(); i++) {
            int digit = digitsWithoutCheck.charAt(i) - '0';
            if (((digitsWithoutCheck.length() - 1 - i) & 1) == 0) {
                digit *= 2;
                digit = (digit / 10) + (digit % 10);
            }
            sum += digit;
        }
        int checkDigit = (10 - (sum % 10)) % 10;
        return digitsWithoutCheck + checkDigit;
    }

    static void clearProcessCacheForTesting() {
        synchronized (SEED_LOCK) {
            sSeed = null;
        }
        synchronized (ANDROID_ID_LOCK) {
            sAndroidIds.clear();
        }
    }
}
