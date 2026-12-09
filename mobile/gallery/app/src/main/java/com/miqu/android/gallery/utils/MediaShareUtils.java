package com.miqu.android.gallery.utils;


import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.util.ArrayList;
import java.util.List;

public class MediaShareUtils {

    public static void shareMedia(Context context, List<Uri> uris) {
        if (uris == null || uris.isEmpty()) return;

        Intent shareIntent;

        if (uris.size() == 1) {
            shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.putExtra(Intent.EXTRA_STREAM, uris.get(0));
            shareIntent.setClipData(
                    ClipData.newUri(
                            context.getContentResolver(),
                            "shared_media",
                            uris.get(0)
                    )
            );
        } else {
            shareIntent = new Intent(Intent.ACTION_SEND_MULTIPLE);
            shareIntent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<>(uris));

            ClipData clipData = ClipData.newUri(
                    context.getContentResolver(),
                    "shared_media",
                    uris.get(0)
            );
            for (int i = 1; i < uris.size(); i++) {
                clipData.addItem(new ClipData.Item(uris.get(i)));
            }
            shareIntent.setClipData(clipData);
        }

        // Setting MIME type to handle both images and videos seamlessly
        shareIntent.setType("*/*");
        shareIntent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        Intent chooserIntent = Intent.createChooser(shareIntent, "Share to");
        context.startActivity(chooserIntent);
    }
}