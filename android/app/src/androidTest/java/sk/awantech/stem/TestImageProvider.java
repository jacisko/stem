package sk.awantech.stem;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Serves the files of one folder by name, and takes them in the same way. A name
 * starting with "slow-" is slow to read.
 *
 * It runs in the test package's own process, which cannot read the app's folders
 * and has none of the libraries the app brings, the Kotlin one included. Hence
 * its own folder, and Java.
 */
public class TestImageProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode.equals("r") && uri.getLastPathSegment().startsWith("slow-")) {
            SystemClock.sleep(2_000);
        }
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.parseMode(mode));
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        String[] columns = projection != null
                ? projection
                : new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        File file = file(uri);
        MatrixCursor cursor = new MatrixCursor(columns);
        MatrixCursor.RowBuilder row = cursor.newRow();
        row.add(OpenableColumns.DISPLAY_NAME, file.getName());
        row.add(OpenableColumns.SIZE, file.length());
        return cursor;
    }

    private File file(Uri uri) {
        return new File(getContext().getCacheDir(), uri.getLastPathSegment());
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
