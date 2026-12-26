package dev.codex.pickup;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.util.Base64;

import java.security.SecureRandom;

public final class BootstrapProvider extends ContentProvider {
    static synchronized String token(Context context) {
        SharedPreferences preferences = context.getSharedPreferences("bootstrap", Context.MODE_PRIVATE);
        String saved = preferences.getString("token", null);
        if (saved != null) return saved;
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String token = Base64.encodeToString(random, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        if (!preferences.edit().putString("token", token).commit()) {
            throw new IllegalStateException("无法保存激活信息");
        }
        return token;
    }

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if (Binder.getCallingUid() != 2000 || !"activation_token".equals(method)) {
            throw new SecurityException("ADB shell required");
        }
        Bundle result = new Bundle();
        result.putString("activation", token(getContext()));
        return result;
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
