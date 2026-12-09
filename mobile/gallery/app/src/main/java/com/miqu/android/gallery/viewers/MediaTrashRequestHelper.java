package com.miqu.android.gallery.viewers;

import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import java.util.Collection;

public class MediaTrashRequestHelper {
    public static PendingIntent createWriteAccessRequest(Context context, Collection<Uri> uris) {
        ContentResolver resolver = context.getContentResolver();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return MediaStore.createWriteRequest(resolver, uris);
        }
        return null;
    }


    public static PendingIntent createTrashRequest(Context context, Collection<Uri> uris, boolean trashValue) {
        ContentResolver resolver = context.getContentResolver();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return MediaStore.createTrashRequest(resolver, uris, trashValue);
        }
        return null;
    }
}
