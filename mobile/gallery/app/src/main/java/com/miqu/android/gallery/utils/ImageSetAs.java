package com.miqu.android.gallery.utils;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

public class ImageSetAs {
    public static void setAs(Context context, Uri imageUri){
        Intent chooserIntent = new Intent(Intent.ACTION_ATTACH_DATA);
        chooserIntent.setDataAndType(imageUri, "image/*");
        chooserIntent.putExtra("mimeType", "image/*");
        chooserIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(Intent.createChooser(chooserIntent, "Set image as..."));

    }
}
