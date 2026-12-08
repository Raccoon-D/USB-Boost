package dev.raccoond.usbboost;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/** Shares the extracted update APK with Android's package installer. */
public final class ApkFileProvider extends ContentProvider {
    private static final String FILE_NAME = "usb-boost-update.apk";

    public static Uri getUpdateUri(Context context) {
        return new Uri.Builder()
                .scheme("content")
                .authority(context.getPackageName() + ".apkprovider")
                .appendPath("update.apk")
                .build();
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        File apk = getApkFile();
        String[] columns = projection == null
                ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}
                : projection;
        MatrixCursor result = new MatrixCursor(columns, 1);
        Object[] values = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) {
                values[i] = FILE_NAME;
            } else if (OpenableColumns.SIZE.equals(columns[i])) {
                values[i] = apk.exists() ? apk.length() : 0L;
            }
        }
        result.addRow(values);
        return result;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode) || uri.getPathSegments().size() != 1
                || !"update.apk".equals(uri.getLastPathSegment())) {
            throw new FileNotFoundException("Unsupported update file request.");
        }
        File apk = getApkFile();
        if (!apk.isFile()) {
            throw new FileNotFoundException("The update APK is not ready.");
        }
        return ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only provider.");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider.");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider.");
    }

    private File getApkFile() {
        Context context = getContext();
        if (context == null) {
            return new File("/dev/null/usb-boost-update.apk");
        }
        return new File(context.getFilesDir(), FILE_NAME);
    }
}

