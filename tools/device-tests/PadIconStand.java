import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.view.View;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.*;
import java.util.WeakHashMap;

/**
 * Isolated stand: loads the PAD launcher classes (from OplusPadLauncher 16.6.17)
 * and the CherryPick module classes into app_process, then calls the module's
 * real drawMaterial() on a real pad OplusFastBitmapDrawable.
 * Nothing is installed; no launcher process is touched.
 */
public final class PadIconStand {
    static final String OUT = "/data/local/tmp/cherrypick-stand";
    static final int W = 300, H = 300, ICON = 149;
    static Class<?> prefs;
    static Method drawMaterial;
    static Object hookInstance;

    static Class<?> cls(String n) throws Exception { return Class.forName(n); }

    static void setStatic(String className, String name, Object value) throws Exception {
        Field f = cls(className).getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, value);
    }

    static Bitmap makeIcon(int size, int plate) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(plate);
        c.drawRoundRect(new RectF(0, 0, size, size), size * 0.22f, size * 0.22f, p);
        p.setColor(Color.WHITE);
        float cx = size / 2f, cy = size / 2f;
        c.drawCircle(cx, cy, size * 0.28f, p);
        p.setColor(plate);
        c.drawCircle(cx, cy, size * 0.12f, p);
        p.setColor(Color.WHITE);
        RectF bar = new RectF(size * 0.30f, cy - size * 0.045f, size * 0.70f, cy + size * 0.045f);
        c.drawRect(bar, p);
        return b;
    }

    static Bitmap makeWallpaper() {
        Bitmap b = Bitmap.createBitmap(849, 600, Bitmap.Config.ARGB_8888);
        int[] cols = {Color.rgb(220, 90, 70), Color.rgb(70, 130, 220), Color.rgb(90, 190, 140), Color.rgb(240, 200, 90)};
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 849, 600, new int[]{cols[0], cols[1], cols[2], cols[3]}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 849, 600, p);
        p.setShader(null);
        p.setColor(Color.WHITE);
        c.drawCircle(300, 250, 90, p);
        return b;
    }

    static void setupPrefs(Context context, Bitmap wallpaper) throws Exception {
        prefs = cls("com.cosmod.launcherglass.xposed.PrefsHelper");
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "enabled", true);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "gpuEffects", true);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "blurEnabled", true);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "blurStyle", 3);        // Kyant (Liquid)
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "bgOpacity", 35);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "blurRadius", 25);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "gradientOpacity", 50);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "iconStroke", true);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "strokeOpacity", 40);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "glyphShadow", true);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "shadowOpacity", 40);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "legacyGlassEdge", false);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "optimizeMiniIcons", true);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "liveFps", 30);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "colorOnlySmallFolderIcons", false);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "artworkDetection", false);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "appWindowTilt", false);

        Class<?> pal = cls("com.cosmod.launcherglass.util.IconPalette");
        Constructor<?> ctor = null;
        for (Constructor<?> c : pal.getDeclaredConstructors()) {
            if (c.getParameterCount() == 12) ctor = c;
        }
        ctor.setAccessible(true);
        Object palette = ctor.newInstance(true, -15051197, -11210562, false, 161, 100,
                false, false, 3, true, null, 100);
        setStatic("com.cosmod.launcherglass.xposed.PrefsHelper", "iconPalette", palette);

        Class<?> helper = cls("com.cosmod.launcherglass.util.WallpaperHelper");
        setStatic("com.cosmod.launcherglass.util.WallpaperHelper", "appContext", context);
        setStatic("com.cosmod.launcherglass.util.WallpaperHelper", "blurredWallpaper", wallpaper);
        setStatic("com.cosmod.launcherglass.util.WallpaperHelper", "cachedBlurRadius", 25);
        setStatic("com.cosmod.launcherglass.util.WallpaperHelper", "cachedRevision", 0L);
        setStatic("com.cosmod.launcherglass.util.WallpaperHelper", "sourceRevision", 0L);

        Class<?> feature = cls("com.cosmod.launcherglass.xposed.FeaturePolicy");
        setStatic("com.cosmod.launcherglass.xposed.FeaturePolicy", "icons", true);
        setStatic("com.cosmod.launcherglass.xposed.FeaturePolicy", "drawerStyling", true);
        setStatic("com.cosmod.launcherglass.xposed.FeaturePolicy", "desktop", true);
        setStatic("com.cosmod.launcherglass.xposed.FeaturePolicy", "layout", true);
    }

    static void save(Bitmap b, String name) throws Exception {
        File dir = new File(OUT);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new Exception("mkdir failed " + OUT);
        Bitmap soft = b.getConfig() == Bitmap.Config.ARGB_8888 ? b : b.copy(Bitmap.Config.ARGB_8888, false);
        File f = new File(dir, name);
        try (FileOutputStream o = new FileOutputStream(f)) { soft.compress(Bitmap.CompressFormat.PNG, 100, o); }
        long sum = 0; int nonEmpty = 0;
        int[] row = new int[soft.getWidth()];
        for (int y = 0; y < soft.getHeight(); y += 3) {
            soft.getPixels(row, 0, row.length, 0, y, row.length, 1);
            for (int x = 0; x < soft.getWidth(); x += 3) {
                int px = row[x];
                if ((px >>> 24) > 16) nonEmpty++;
                sum += (px & 0xff) + ((px >> 8) & 0xff) + ((px >> 16) & 0xff);
            }
        }
        System.out.println("SAVED " + name + " " + soft.getWidth() + "x" + soft.getHeight() + " nonEmpty=" + nonEmpty);
    }

    static Bitmap renderHardware(RenderNode node) throws Exception {
        Method m = HardwareRenderer.class.getDeclaredMethod("createHardwareBitmap", RenderNode.class, int.class, int.class);
        m.setAccessible(true);
        Bitmap hw = (Bitmap) m.invoke(null, node, W, H);
        Bitmap soft = hw.copy(Bitmap.Config.ARGB_8888, false);
        hw.recycle();
        node.discardDisplayList();
        return soft;
    }

    static void drawWallpaper(Canvas c, Bitmap wall) {
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        c.drawBitmap(wall, null, new Rect(0, 0, W, H), p);
    }

    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        Object at = Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
        Context context = (Context) at.getClass().getMethod("getSystemContext").invoke(at);
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> { e.printStackTrace(); System.exit(1); });
        try {
            Class<?> shared = Class.forName("com.android.internal.os.ApplicationSharedMemory");
            shared.getMethod("setInstance", shared).invoke(null, shared.getMethod("create").invoke(null));
        } catch (Throwable ignored) {}

        Bitmap icon = makeIcon(157, Color.rgb(72, 57, 64));
        Bitmap wallpaper = makeWallpaper();
        setupPrefs(context, wallpaper);

        Class<?> ofd = cls("com.oplus.icons.OplusFastBitmapDrawable");
        Constructor<?> iconCtor = ofd.getConstructor(Bitmap.class);

        hookInstance = cls("com.cosmod.launcherglass.xposed.IconGlassHook").getField("INSTANCE").get(null);
        drawMaterial = cls("com.cosmod.launcherglass.xposed.IconGlassHook")
                .getDeclaredMethod("drawMaterial", Drawable.class, Canvas.class, Rect.class);
        drawMaterial.setAccessible(true);
        Field drawingView = cls("com.cosmod.launcherglass.xposed.IconGlassHook").getDeclaredField("drawingView");
        drawingView.setAccessible(true);
        ThreadLocal<Object> dv = (ThreadLocal<Object>) drawingView.get(hookInstance);

        // ---- native baseline, software ----
        {
            Drawable d = (Drawable) iconCtor.newInstance(icon);
            d.setBounds(0, 0, ICON, ICON);
            Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            drawWallpaper(c, wallpaper);
            c.save(); c.translate(75, 75); d.draw(c); c.restore();
            save(out, "01_native_sw.png");
        }

        // ---- material, software, no owner ----
        {
            Drawable d = (Drawable) iconCtor.newInstance(icon);
            d.setBounds(0, 0, ICON, ICON);
            dv.set(null);
            Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            drawWallpaper(c, wallpaper);
            c.save(); c.translate(75, 75);
            boolean ok = (Boolean) drawMaterial.invoke(hookInstance, d, c, new Rect(0, 0, ICON, ICON));
            c.restore();
            System.out.println("material sw ok=" + ok);
            save(out, "02_material_sw.png");
        }

        // ---- native baseline, hardware ----
        {
            Drawable d = (Drawable) iconCtor.newInstance(icon);
            d.setBounds(0, 0, ICON, ICON);
            RenderNode node = new RenderNode("stand-native-hw"); node.setPosition(0, 0, W, H);
            Canvas c = node.beginRecording(W, H);
            drawWallpaper(c, wallpaper);
            c.save(); c.translate(75, 75); d.draw(c); c.restore();
            node.endRecording();
            Bitmap out = renderHardware(node);
            save(out, "03_native_hw.png");
        }

        // ---- material, hardware, no owner (binding == null) ----
        {
            Drawable d = (Drawable) iconCtor.newInstance(icon);
            d.setBounds(0, 0, ICON, ICON);
            dv.set(null);
            RenderNode node = new RenderNode("stand-material-hw"); node.setPosition(0, 0, W, H);
            Canvas c = node.beginRecording(W, H);
            drawWallpaper(c, wallpaper);
            c.save(); c.translate(75, 75);
            boolean ok = (Boolean) drawMaterial.invoke(hookInstance, d, c, new Rect(0, 0, ICON, ICON));
            c.restore();
            node.endRecording();
            System.out.println("material hw(no owner) ok=" + ok);
            Bitmap out = renderHardware(node);
            save(out, "04_material_hw_noowner.png");
        }

        // ---- material, hardware, with an owner view (binding path) ----
        {
            Drawable d = (Drawable) iconCtor.newInstance(icon);
            d.setBounds(0, 0, ICON, ICON);
            View owner = new View(context);
            owner.layout(0, 0, 300, 300);
            dv.set(owner);
            RenderNode node = new RenderNode("stand-material-owner"); node.setPosition(0, 0, W, H);
            Canvas c = node.beginRecording(W, H);
            drawWallpaper(c, wallpaper);
            c.save(); c.translate(75, 75);
            boolean ok = (Boolean) drawMaterial.invoke(hookInstance, d, c, new Rect(0, 0, ICON, ICON));
            c.restore();
            node.endRecording();
            System.out.println("material hw(owner) ok=" + ok);
            Bitmap out = renderHardware(node);
            dv.set(null);
            save(out, "05_material_hw_owner.png");
        }

        System.out.println("DONE");
        System.out.flush();
        // HWUI teardown of an app_process without a window can abort or hang
        // after all output is written; leave immediately.
        Runtime.getRuntime().halt(0);
    }
}
