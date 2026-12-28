package dev.codex.pickup;

import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;

/** Runs only under the Android shell and listens only on device loopback. */
public final class ShellHelper {
    static final int PORT = 39761;
    static final int DEBUG_PORT = 39762;
    static final int WIDTH = 1080;
    static final int HEIGHT = 1920;
    private static final int EXTENDED_DISPLAY_FLAGS = (1 << 6) | (1 << 7);
    private static final int TRUSTED_DISPLAY_FLAGS = (1 << 10) | (1 << 11) | (1 << 13);
    private static final int FOCUS_DISPLAY_FLAGS = (1 << 14) | (1 << 15);

    public static void main(String[] args) throws Exception {
        if (android.os.Process.myUid() != 2000) throw new SecurityException("ADB shell required");
        String appPackage = args.length > 0 && args[0].matches("[A-Za-z0-9_.]+") ? args[0] : "dev.codex.pickup";
        String token = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.US_ASCII)).readLine();
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw new SecurityException("Missing activation");
        Looper.prepareMainLooper();
        Context context = shellContext();
        SourceApp.resolveInstalled(context.getPackageManager());
        new Thread(() -> serve(context, token, appPackage), "Parcel loopback").start();
        Looper.loop();
    }

    /** 同包名 release 用 39761，debug 并存包 (applicationIdSuffix .debug) 用 39762，避免两个助手抢端口。 */
    static int portFor(Context context) {
        return portForPackage(context.getPackageName());
    }

    static int portForPackage(String packageName) {
        return "dev.codex.pickup.debug".equals(packageName) ? DEBUG_PORT : PORT;
    }

    private static Context shellContext() throws Exception {
        Class<?> type = Class.forName("android.app.ActivityThread");
        Constructor<?> constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object thread = constructor.newInstance();
        var current = type.getDeclaredField("sCurrentActivityThread");
        current.setAccessible(true);
        current.set(null, thread);
        Context base = (Context) type.getMethod("getSystemContext").invoke(thread);
        return new ContextWrapper(base) {
            @Override public String getPackageName() { return "com.android.shell"; }
            public String getOpPackageName() { return "com.android.shell"; }
            @Override public Context getApplicationContext() { return this; }
            @Override public AttributionSource getAttributionSource() {
                return new AttributionSource.Builder(2000).setPackageName("com.android.shell").build();
            }
        };
    }

    private static void serve(Context context, String token, String appPackage) {
        try (ServerSocket server = new ServerSocket()) {
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), portForPackage(appPackage)), 4);
            while (true) {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(3000);
                    handle(socket, context, token);
                } catch (Exception ignored) {
                    // A stopped client releases its display inside handle().
                }
            }
        } catch (Exception exception) {
            System.err.println("Pickup helper: " + exception.getClass().getSimpleName());
            System.exit(1);
        }
    }

    private static void handle(Socket socket, Context context, String token) throws Exception {
        DataInputStream input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        DataOutputStream output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        if (!MessageDigest.isEqual(token.getBytes(StandardCharsets.US_ASCII), input.readUTF().getBytes(StandardCharsets.US_ASCII))) return;
        output.writeBoolean(true);
        output.flush();
        socket.setSoTimeout(25000);
        DisplaySession display = null;
        try {
            while (true) {
                String request = input.readUTF();
                if ("CLOSE".equals(request)) return;
                try {
                    SourceApp source = SourceApp.fromCommand(request);
                    if (source != null) {
                        if (display != null) throw new IllegalStateException("Display already open");
                        display = new DisplaySession(context);
                        display.launch(source.launcher());
                        output.writeBoolean(true);
                        output.writeInt(display.id());
                    } else if (display != null) {
                        switch (request) {
                            case "TAP" -> {
                                display.tap(input.readInt(), input.readInt());
                                output.writeBoolean(true);
                            }
                            case "SCROLL" -> {
                                int distance = input.readInt();
                                display.scroll(distance);
                                output.writeBoolean(true);
                            }
                            case "BACK" -> {
                                display.runInput("keyevent", "KEYCODE_BACK");
                                output.writeBoolean(true);
                            }
                            case "FRAME" -> {
                                byte[] frame = display.frame();
                                output.writeBoolean(true);
                                output.writeInt(frame.length);
                                output.write(frame);
                            }
                            default -> throw new IllegalArgumentException("Unknown operation");
                        }
                    } else {
                        throw new IllegalStateException("Display not open");
                    }
                } catch (Exception exception) {
                    output.writeBoolean(false);
                    Throwable detail = exception.getCause() == null ? exception : exception.getCause();
                    output.writeUTF(detail.getClass().getSimpleName() + ": " + String.valueOf(detail.getMessage()));
                    output.flush();
                    return;
                }
                output.flush();
            }
        } finally {
            if (display != null) display.close();
        }
    }

    private static final class DisplaySession implements AutoCloseable {
        private final HandlerThread frames = new HandlerThread("Pickup display frames");
        private final ImageReader reader = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 3);
        private final Object frameLock = new Object();
        private Image image;
        private VirtualDisplay display;

        DisplaySession(Context context) throws Exception {
            frames.start();
            reader.setOnImageAvailableListener(source -> {
                synchronized (frameLock) {
                    if (image != null) image.close();
                    image = source.acquireLatestImage();
                    frameLock.notifyAll();
                }
            }, new Handler(frames.getLooper()));
            try {
                Constructor<DisplayManager> constructor = DisplayManager.class.getDeclaredConstructor(Context.class);
                constructor.setAccessible(true);
                int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
                    | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | EXTENDED_DISPLAY_FLAGS;
                if (Build.VERSION.SDK_INT >= 33) flags |= TRUSTED_DISPLAY_FLAGS;
                if (Build.VERSION.SDK_INT >= 34) flags |= FOCUS_DISPLAY_FLAGS;
                display = constructor.newInstance(context).createVirtualDisplay(
                    "PickupInbox", WIDTH, HEIGHT, 420, reader.getSurface(), flags);
                if (display == null || id() <= 0) throw new IllegalStateException("Virtual display unavailable");
            } catch (Exception failure) {
                close();
                throw failure;
            }
        }

        int id() { return display.getDisplay().getDisplayId(); }

        void launch(String component) throws Exception {
            // 清掉该应用在虚拟屏上的旧任务栈，避免上次停在频道/详情页导致下次扫描进错页面
            run("am", "start", "-W", "--activity-clear-task", "--display", Integer.toString(id()), "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LAUNCHER", "-n", component);
        }

        void tap(int x, int y) throws Exception {
            if (x < 0 || x >= WIDTH || y < 0 || y >= HEIGHT) throw new IllegalArgumentException("Invalid coordinates");
            runInput("tap", Integer.toString(x), Integer.toString(y));
        }

        void scroll(int distance) throws Exception {
            if (distance < -1000 || distance > 1000 || distance == 0) throw new IllegalArgumentException("Invalid distance");
            int start = distance > 0 ? 1550 : 650;
            runInput("swipe", "565", Integer.toString(start), "565", Integer.toString(start - distance), "520");
        }

        void runInput(String... args) throws Exception {
            String[] command = new String[args.length + 3];
            command[0] = "input";
            command[1] = "-d";
            command[2] = Integer.toString(id());
            System.arraycopy(args, 0, command, 3, args.length);
            run(command);
        }

        byte[] frame() throws Exception {
            Bitmap padded;
            synchronized (frameLock) {
                if (image == null) frameLock.wait(1600);
                if (image == null) throw new IllegalStateException("Virtual display produced no image");
                Image.Plane plane = image.getPlanes()[0];
                int strideWidth = plane.getRowStride() / plane.getPixelStride();
                padded = Bitmap.createBitmap(strideWidth, HEIGHT, Bitmap.Config.ARGB_8888);
                plane.getBuffer().rewind();
                padded.copyPixelsFromBuffer(plane.getBuffer());
            }
            Bitmap bitmap = padded.getWidth() == WIDTH ? padded : Bitmap.createBitmap(padded, 0, 0, WIDTH, HEIGHT);
            try (ByteArrayOutputStream memory = new ByteArrayOutputStream()) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 91, memory)) throw new IllegalStateException("Screenshot failed");
                return memory.toByteArray();
            } finally {
                bitmap.recycle();
                if (bitmap != padded) padded.recycle();
            }
        }

        @Override public void close() {
            if (display != null) display.release();
            frames.quitSafely();
            try { frames.join(1000); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            synchronized (frameLock) {
                if (image != null) { image.close(); image = null; }
                reader.close();
            }
        }
    }

    private static void run(String... args) throws Exception {
        java.lang.Process process = new ProcessBuilder(args).redirectErrorStream(true).start();
        try {
            if (!process.waitFor(8, TimeUnit.SECONDS)) throw new IllegalStateException("Device action timed out");
            String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (process.exitValue() != 0 || result.contains("Error:")) throw new IllegalStateException("Device action failed");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
