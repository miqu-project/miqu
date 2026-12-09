package com.anis.android.search.lens;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.util.Log;

import com.googlecode.tesseract.android.TessBaseAPI;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

public class OCRProcessor {

    private TessBaseAPI tessBaseAPI;
    private Context context;
    private OCRCallback callback;

    public OCRProcessor(Context context, OCRCallback callback) {
        this.context = context;
        this.callback = callback;
        startTessAPI();
    }

    private void startTessAPI() {

            if (tessBaseAPI == null) {
                tessBaseAPI = new TessBaseAPI();



                String langDataPath = context.getFilesDir() + "/tesseract/";
                File languageFile = new File(langDataPath, "tessdata/eng.traineddata");
                if (!languageFile.exists())  {
                    callback.onOCRComplete("Please set up lens first.\nGo to Settings/Configure Lens.");
                    return;
                }
                tessBaseAPI.init(langDataPath, "eng");
            }
    }

    public void processImage(Bitmap bitmap) {
        String extractedText = "";
        try {
            if (bitmap == null) {
                Log.e("OCRProcessor", "Failed to decode Bitmap from URI.");
                callback.onOCRComplete("Failed to decode image");
                return;
            }
            tessBaseAPI.setImage(bitmap);
            extractedText = tessBaseAPI.getUTF8Text();
            callback.onOCRComplete(extractedText);

        } finally {
            if (bitmap != null) {
                bitmap.recycle();
                bitmap = null;
            }
        }
    }



    public void recycle() {
        if (tessBaseAPI != null) tessBaseAPI.recycle();
    }




    public interface OCRCallback {
        void onOCRComplete(String extractedText);
    }
}
