package top.niunaijun.blackbox.utils;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.CRC32;

import org.tukaani.xz.XZInputStream;

/** Resolves Meta APK layout resources stored in assets/layouts.bin.spo. */
public final class PackedLayoutResources extends Resources {
    private static final String TAG = "ClonyPackedLayouts";
    private static final byte[] XZ_MAGIC = new byte[]{(byte) 0xfd, 0x37, 0x7a, 0x58, 0x5a};
    private static final Map<String, byte[]> sLayoutBundles = new ConcurrentHashMap<>();
    private static final Map<XmlResourceParser, Object> sOpenXmlBlocks =
            new WeakHashMap<>();

    private final String mSourceDir;
    private final String mPackageName;
    private final Resources mBase;

    private PackedLayoutResources(Resources base, String packageName, String sourceDir) {
        super(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration());
        mBase = base;
        mPackageName = packageName == null ? "unknown" : packageName;
        mSourceDir = sourceDir == null ? "" : sourceDir;
    }

    /** Installs a Resources subclass on the package context and its LoadedApk. */
    public static boolean install(Context context, Object loadedApk, String sourceDir) {
        if (context == null || loadedApk == null) return false;
        Resources base = context.getResources();
        try (InputStream ignored = base.getAssets().open("layouts.bin.spo")) {
            ClassLoader classLoader = black.android.app.BRLoadedApk.get(loadedApk).getClassLoader();
            if (classLoader == null) classLoader = context.getClassLoader();
            bindResourceClassLoader(base, classLoader);
            PackedLayoutResources packed = new PackedLayoutResources(base,
                    context.getPackageName(), sourceDir);
            bindResourceClassLoader(packed, classLoader);
            black.android.app.BRContextImpl.get(context)._set_mResources(packed);
            black.android.app.BRLoadedApk.get(loadedApk)._set_mResources(packed);
            Slog.i(TAG, "packed layout support installed package=" + context.getPackageName()
                    + " source=" + sourceDir + " assets=" + base.getAssets());
            return true;
        } catch (Throwable error) {
            Slog.d(TAG, "packed layout bundle not present package=" + context.getPackageName()
                    + " reason=" + error.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Activities can cache a Meta Resources subclass before the package Context is wrapped.
     * Wrap that cached resource object too, while delegating regular lookups to it so the
     * package's normal resource behavior (including Instagram's custom resource loader) stays
     * intact.
     */
    public static void installForActivity(Activity activity) {
        if (activity == null) return;
        try {
            Resources activityResources = activity.getResources();
            ClassLoader classLoader = activity.getClassLoader();
            bindResourceClassLoader(activityResources, classLoader);
            String sourceDir = activity.getApplicationInfo() == null
                    ? null : activity.getApplicationInfo().sourceDir;
            try (InputStream ignored = activityResources.getAssets().open("layouts.bin.spo")) {
                PackedLayoutResources packed = activityResources instanceof PackedLayoutResources
                        ? (PackedLayoutResources) activityResources
                        : new PackedLayoutResources(activityResources,
                                activity.getPackageName(), sourceDir);
                bindResourceClassLoader(packed, classLoader);
                Context context = activity.getBaseContext();
                while (context instanceof ContextWrapper) {
                    Context next = ((ContextWrapper) context).getBaseContext();
                    if (next == null || next == context) break;
                    context = next;
                }
                if (context != null) {
                    Object loadedApk = black.android.app.BRContextImpl.get(context).mPackageInfo();
                    black.android.app.BRContextImpl.get(context)._set_mResources(packed);
                    if (loadedApk != null) {
                        black.android.app.BRLoadedApk.get(loadedApk)._set_mResources(packed);
                    }
                }
                if (activity instanceof ContextThemeWrapper) {
                    java.lang.reflect.Field resourcesField =
                            ContextThemeWrapper.class.getDeclaredField("mResources");
                    resourcesField.setAccessible(true);
                    resourcesField.set(activity, packed);
                }
                Slog.i(TAG, "activity packed layout support installed package="
                        + activity.getPackageName() + " activity=" + activity.getClass().getName()
                        + " previous=" + activityResources.getClass().getName());
            }
        } catch (Throwable error) {
            Slog.w(TAG, "could not install activity packed layout resources activity="
                    + activity.getClass().getName(), error);
        }
    }

    /** Rebinds the application context after the guest Application initializes its resources. */
    public static void installForApplication(android.app.Application application) {
        if (application == null || !"com.instagram.android".equals(application.getPackageName())) {
            return;
        }
        Context context = application.getBaseContext();
        while (context instanceof ContextWrapper) {
            Context next = ((ContextWrapper) context).getBaseContext();
            if (next == null || next == context) break;
            context = next;
        }
        if (context == null) return;
        try {
            Object loadedApk = black.android.app.BRContextImpl.get(context).mPackageInfo();
            Resources base = context.getResources();
            ClassLoader classLoader = application.getClassLoader();
            bindResourceClassLoader(base, classLoader);
            String sourceDir = application.getApplicationInfo() == null
                    ? null : application.getApplicationInfo().sourceDir;
            try (InputStream ignored = base.getAssets().open("layouts.bin.spo")) {
                PackedLayoutResources packed = base instanceof PackedLayoutResources
                        ? (PackedLayoutResources) base
                        : new PackedLayoutResources(base, application.getPackageName(), sourceDir);
                bindResourceClassLoader(packed, classLoader);
                black.android.app.BRContextImpl.get(context)._set_mResources(packed);
                if (loadedApk != null) {
                    black.android.app.BRLoadedApk.get(loadedApk)._set_mResources(packed);
                }
                Slog.i(TAG, "application packed layout support installed package="
                        + application.getPackageName() + " context=" + context.getClass().getName()
                        + " previous=" + base.getClass().getName());
            }
        } catch (Throwable error) {
            Slog.w(TAG, "could not install application packed layout resources package="
                    + application.getPackageName(), error);
        }
    }

    /** Keep XML drawable inflation inside the guest APK's class space. */
    private static void bindResourceClassLoader(Resources resources, ClassLoader classLoader) {
        if (resources == null || classLoader == null) return;
        try {
            Field resourceLoader = Resources.class.getDeclaredField("mClassLoader");
            resourceLoader.setAccessible(true);
            ClassLoader previousLoader = (ClassLoader) resourceLoader.get(resources);
            if (previousLoader == classLoader) return;
            resourceLoader.set(resources, classLoader);

            // Resources caches a DrawableInflater created with its original loader.
            // Clear it so custom drawable classes in the cloned APK resolve correctly.
            Field drawableInflater = Resources.class.getDeclaredField("mDrawableInflater");
            drawableInflater.setAccessible(true);
            drawableInflater.set(resources, null);
            Slog.i(TAG, "resource drawable classloader rebound resource="
                    + resources.getClass().getName() + " previous="
                    + (previousLoader == null ? "null" : previousLoader.getClass().getName())
                    + " guest=" + classLoader.getClass().getName());
        } catch (Throwable error) {
            Slog.w(TAG, "could not bind guest drawable classloader resource="
                    + resources.getClass().getName() + " guest="
                    + classLoader.getClass().getName() + " reason="
                    + error.getClass().getSimpleName(), error);
        }
    }

    @Override
    public XmlResourceParser getLayout(int id) throws NotFoundException {
        TypedValue value = new TypedValue();
        mBase.getValue(id, value, true);
        String packedPath = value.string == null ? null : value.string.toString();
        LayoutReference reference = parseReference(packedPath);
        if (reference == null) return mBase.getLayout(id);

        try {
            byte[] bundle = getLayoutBundle();
            long end = reference.offset + reference.length;
            if (reference.offset < 0 || reference.length <= 0 || end > bundle.length) {
                throw new IllegalArgumentException("layout range outside layouts.bin: offset="
                        + reference.offset + " length=" + reference.length
                        + " bundleBytes=" + bundle.length);
            }
            byte[] xml = Arrays.copyOfRange(bundle, (int) reference.offset, (int) end);
            CRC32 crc = new CRC32();
            crc.update(xml);
            int crcTail = (int) (crc.getValue() & 0xffffL);
            if (crcTail != reference.crcTail) {
                throw new IllegalArgumentException("layout CRC tail mismatch expected=0x"
                        + Integer.toHexString(reference.crcTail) + " actual=0x"
                        + Integer.toHexString(crcTail));
            }

            XmlResourceParser parser = createParser(xml);
            Slog.i(TAG, "packed layout opened package=" + mPackageName
                    + " resourceId=0x" + Integer.toHexString(id)
                    + " resource=" + safeResourceName(id)
                    + " offset=0x" + Long.toHexString(reference.offset)
                    + " bytes=" + reference.length + " crcTail=0x"
                    + Integer.toHexString(reference.crcTail));
            return parser;
        } catch (Throwable error) {
            Slog.e(TAG, "packed layout load failed package=" + mPackageName
                    + " resourceId=0x" + Integer.toHexString(id)
                    + " resource=" + safeResourceName(id)
                    + " path=" + packedPath, error);
            throw new NotFoundException("Could not load packed layout " + safeResourceName(id)
                    + " from " + packedPath + ": " + error);
        }
    }

    @Override
    public CharSequence getText(int id) throws NotFoundException {
        try {
            return mBase.getText(id);
        } catch (NotFoundException error) {
            // This Instagram build has optional action-bar labels referenced by code but
            // absent from its resource table. Keep those missing labels from aborting Activity
            // creation, while leaving every other missing resource visible as an error.
            if ("com.instagram.android".equals(mPackageName)
                    && (id == 0x7f134b6c || id == 0x7f134a54)) {
                StackTraceElement[] frames = Thread.currentThread().getStackTrace();
                String callsite = frames.length > 4 ? frames[4].toString() : "unknown";
                Slog.w(TAG, "missing Instagram string fallback id=0x"
                        + Integer.toHexString(id) + " callsite=" + callsite);
                return id == 0x7f134a54 ? "Back" : "";
            }
            throw error;
        }
    }

    @Override
    public Drawable getDrawable(int id) throws NotFoundException {
        return mBase.getDrawable(id);
    }

    @Override
    public Drawable getDrawable(int id, Theme theme) throws NotFoundException {
        return mBase.getDrawable(id, theme);
    }

    @Override
    public Drawable getDrawableForDensity(int id, int density) throws NotFoundException {
        return mBase.getDrawableForDensity(id, density);
    }

    @Override
    public Drawable getDrawableForDensity(int id, int density, Theme theme)
            throws NotFoundException {
        return mBase.getDrawableForDensity(id, density, theme);
    }

    @Override
    public ColorStateList getColorStateList(int id) throws NotFoundException {
        return mBase.getColorStateList(id);
    }

    @Override
    public ColorStateList getColorStateList(int id, Theme theme) throws NotFoundException {
        return mBase.getColorStateList(id, theme);
    }

    @Override
    public int getColor(int id) throws NotFoundException {
        return mBase.getColor(id);
    }

    @Override
    public int getColor(int id, Theme theme) throws NotFoundException {
        return mBase.getColor(id, theme);
    }

    @Override
    public void getValue(int id, TypedValue outValue, boolean resolveRefs)
            throws NotFoundException {
        mBase.getValue(id, outValue, resolveRefs);
    }

    @Override
    public void getValueForDensity(int id, int density, TypedValue outValue,
                                   boolean resolveRefs) throws NotFoundException {
        mBase.getValueForDensity(id, density, outValue, resolveRefs);
    }

    private byte[] getLayoutBundle() throws Exception {
        byte[] cached = sLayoutBundles.get(mSourceDir);
        if (cached != null) return cached;
        byte[] packed;
        try (InputStream input = getAssets().open("layouts.bin.spo");
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            copy(input, output);
            packed = output.toByteArray();
        }
        int streamStart = findXzStream(packed);
        if (streamStart < 0) {
            throw new IllegalArgumentException("layouts.bin.spo has no XZ stream; bytes="
                    + packed.length);
        }
        byte[] unpacked;
        try (XZInputStream input = new XZInputStream(
                new ByteArrayInputStream(packed, streamStart, packed.length - streamStart));
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            copy(input, output);
            unpacked = output.toByteArray();
        }
        sLayoutBundles.put(mSourceDir, unpacked);
        Slog.i(TAG, "packed layout bundle decoded source=" + mSourceDir
                + " packedBytes=" + packed.length + " xzOffset=" + streamStart
                + " layoutBytes=" + unpacked.length);
        return unpacked;
    }

    private static XmlResourceParser createParser(byte[] xml) throws Exception {
        Class<?> xmlBlockClass = Class.forName("android.content.res.XmlBlock");
        Constructor<?> constructor = xmlBlockClass.getDeclaredConstructor(byte[].class);
        constructor.setAccessible(true);
        Object block = constructor.newInstance((Object) xml);
        Method newParser = xmlBlockClass.getDeclaredMethod("newParser");
        newParser.setAccessible(true);
        XmlResourceParser parser = (XmlResourceParser) newParser.invoke(block);
        synchronized (sOpenXmlBlocks) {
            sOpenXmlBlocks.put(parser, block);
        }
        return parser;
    }

    private static LayoutReference parseReference(String value) {
        if (value == null || !value.startsWith("L|")) return null;
        String[] parts = value.split("\\|");
        if (parts.length != 4) return null;
        try {
            return new LayoutReference(Long.parseLong(parts[1], 16),
                    Integer.parseInt(parts[2], 16), Integer.parseInt(parts[3], 16));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private String safeResourceName(int id) {
        try {
            return mBase.getResourceName(id);
        } catch (NotFoundException ignored) {
            return "unknown";
        }
    }

    private static int findXzStream(byte[] bytes) {
        outer:
        for (int i = 0; i <= bytes.length - XZ_MAGIC.length; i++) {
            for (int j = 0; j < XZ_MAGIC.length; j++) {
                if (bytes[i + j] != XZ_MAGIC[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static void copy(InputStream input, ByteArrayOutputStream output) throws Exception {
        byte[] buffer = new byte[32 * 1024];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
    }

    private static final class LayoutReference {
        final long offset;
        final int length;
        final int crcTail;

        LayoutReference(long offset, int length, int crcTail) {
            this.offset = offset;
            this.length = length;
            this.crcTail = crcTail;
        }
    }
}
