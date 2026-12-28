package dev.codex.pickup;

import android.content.Context;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.android.AdbMdns;

final class WirelessActivation extends AbsAdbConnectionManager {
    private static final String KEY = "tianji-wireless-client";
    // All inputs to this command come from the installed package and its shell-only provider.
    private static final String START = """
        apk=$(pm path __PKG__ | sed -n 's/^package://p' | head -n 1)
        test -r "$apk" || exit 1
        if ! pidof __HELPER__ >/dev/null; then
          token=$(content call --uri content://__PKG__.bootstrap --method activation_token | sed -n 's/.*activation=\\([A-Za-z0-9_-]*\\).*/\\1/p')
          test "${#token}" = 43 || exit 1
          printf '%s\\n' "$token" | CLASSPATH="$apk" nohup app_process /system/bin --nice-name=__HELPER__ dev.codex.pickup.ShellHelper __PKG__ >/dev/null 2>&1 &
        fi
        for i in 1 2 3 4 5; do
          if pidof __HELPER__ >/dev/null; then echo TIANJI_STARTED; exit 0; fi
          sleep 0.2
        done
        """;

    private final Context context;
    private final PrivateKey privateKey;
    private final Certificate certificate;

    WirelessActivation(Context context) throws Exception {
        this.context = context.getApplicationContext();
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        if (!keys.containsAlias(KEY)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_SIGN)
                .setKeySize(2048)
                // Conscrypt pads the TLS 1.3 signature before asking Keystore for the RSA operation.
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PSS, KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .build());
            generator.generateKeyPair();
        }
        privateKey = (PrivateKey) keys.getKey(KEY, null);
        certificate = keys.getCertificate(KEY);
        setApi(Build.VERSION.SDK_INT);
        setThrowOnUnauthorised(true);
        setTimeout(8, TimeUnit.SECONDS);
    }

    @Override protected PrivateKey getPrivateKey() { return privateKey; }
    @Override protected Certificate getCertificate() { return certificate; }
    @Override protected String getDeviceName() { return "Tianji"; }

    static int localPort(Context context, String serviceType) throws InterruptedException {
        CountDownLatch resolved = new CountDownLatch(1);
        AtomicInteger port = new AtomicInteger();
        AdbMdns discovery = new AdbMdns(context, serviceType, (address, foundPort) -> {
            if (address != null && foundPort > 0 && port.compareAndSet(0, foundPort)) resolved.countDown();
        });
        try {
            discovery.start();
            resolved.await(5, TimeUnit.SECONDS);
            return port.get();
        } finally {
            discovery.stop();
        }
    }

    void activate(int port) throws Exception {
        if (!connect("127.0.0.1", port)) throw new IOException("连接失败");
        String pkg = context.getPackageName();
        String helper = "dev.codex.pickup".equals(pkg) ? "pickup-inbox-helper" : "pickup-inbox-helper-" + pkg.substring(pkg.lastIndexOf('.') + 1);
        String script = START.replace("__PKG__", pkg).replace("__HELPER__", helper);
        try (AdbStream stream = openStream("shell:" + script); InputStream input = stream.openInputStream()) {
            byte[] reply = new byte[256];
            int used = 0;
            while (used < reply.length) {
                int count = input.read(reply, used, reply.length - used);
                if (count < 0) break;
                used += count;
                if (new String(reply, 0, used, StandardCharsets.US_ASCII).contains("TIANJI_STARTED")) return;
            }
            throw new IOException("手机未能启动 Helper");
        }
    }
}
