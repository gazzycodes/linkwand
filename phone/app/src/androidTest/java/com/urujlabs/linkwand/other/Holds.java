package com.urujlabs.linkwand.other;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * The other app's files. "20-a.bin" is a file of 20 MB; "stream-9-b.bin" comes as a stream of 9 MB
 * that nobody knows the size of.
 */
public class Holds extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri u) {
        return "application/octet-stream";
    }

    private static int size(String n) {
        String[] p = n.split("-");
        return Integer.parseInt(p[p.length - 2]);
    }

    private static void fill(OutputStream o, int mb) throws IOException {
        byte[] b = new byte[1 << 20];
        for (int i = 0; i < b.length; i++) b[i] = (byte) (i * 7 % 251);
        for (int i = 0; i < mb; i++) o.write(b);
        o.close();
    }

    @Override
    public Cursor query(Uri u, String[] p, String s, String[] a, String o) {
        String n = u.getLastPathSegment();
        MatrixCursor c =
                new MatrixCursor(new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        c.addRow(new Object[] {n, n.startsWith("stream") ? null : (long) size(n) << 20});
        return c;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        final String n = u.getLastPathSegment();
        try {
            if (n.startsWith("stream")) {
                final ParcelFileDescriptor[] p = ParcelFileDescriptor.createPipe();
                new Thread() {
                    @Override
                    public void run() {
                        try {
                            fill(new ParcelFileDescriptor.AutoCloseOutputStream(p[1]), size(n));
                        } catch (IOException e) {
                        }
                    }
                }.start();
                return p[0];
            }
            File f = new File(getContext().getCacheDir(), n);
            if (!f.exists()) fill(new FileOutputStream(f), size(n));
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException e) {
            throw new FileNotFoundException(n);
        }
    }

    @Override
    public Uri insert(Uri u, ContentValues v) {
        return null;
    }

    @Override
    public int delete(Uri u, String s, String[] a) {
        return 0;
    }

    @Override
    public int update(Uri u, ContentValues v, String s, String[] a) {
        return 0;
    }
}
