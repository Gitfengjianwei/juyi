package dev.codex.pickup;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;

final class HelperConnection implements AutoCloseable {
    static final String NOT_RUNNING = "取件助手尚未启动。";
    private final Socket socket;
    private final DataInputStream input;
    private final DataOutputStream output;
    final int display;

    HelperConnection(Context context, SourceApp source) throws IOException {
        socket = new Socket();
        try {
            socket.connect(new InetSocketAddress("127.0.0.1", ShellHelper.portFor(context)), 1200);
            socket.setSoTimeout(13000);
            input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            output.writeUTF(BootstrapProvider.token(context));
            output.flush();
            if (!input.readBoolean()) throw new IOException("Helper 授权失效，请重新激活。");
            try {
                command(source.openCommand);
            } catch (IOException failure) {
                if ("IllegalStateException: Display not open".equals(failure.getMessage())) {
                    throw new IOException("当前 Helper 版本未支持" + source.label + "，请重新激活。", failure);
                }
                throw failure;
            }
            display = input.readInt();
            if (display <= 0) throw new IOException("未取得独立虚拟屏。");
        } catch (IOException failure) {
            socket.close();
            if (failure instanceof ConnectException) throw new IOException(NOT_RUNNING, failure);
            throw failure;
        }
    }

    void tap(int x, int y) throws IOException { command("TAP", x, y); }
    void scroll(int distance) throws IOException { command("SCROLL", distance); }
    void back() throws IOException { command("BACK"); }

    private void command(String name, int... values) throws IOException {
        output.writeUTF(name);
        for (int value : values) output.writeInt(value);
        output.flush();
        if (!input.readBoolean()) throw new IOException(input.readUTF());
    }

    Bitmap screenshot() throws IOException {
        command("FRAME");
        int length = input.readInt();
        if (length <= 0 || length > 8_000_000) throw new IOException("截图读取失败。");
        byte[] data = new byte[length];
        input.readFully(data);
        Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (bitmap == null) throw new IOException("截图读取失败。");
        return bitmap;
    }

    @Override public void close() throws IOException {
        try {
            output.writeUTF("CLOSE");
            output.flush();
        } catch (IOException ignored) {
            // Closing the socket also releases the display on the helper side.
        } finally {
            socket.close();
        }
    }
}
