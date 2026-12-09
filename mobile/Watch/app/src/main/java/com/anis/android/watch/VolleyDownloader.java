package com.anis.android.watch;

import android.content.Context;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import com.android.volley.RequestQueue;
import com.android.volley.toolbox.Volley;
import com.android.volley.toolbox.StringRequest;
import com.android.volley.VolleyError;
import com.android.volley.Response.Listener;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.List;

public class VolleyDownloader extends Downloader {
    private final RequestQueue requestQueue;

    public VolleyDownloader(Context context) {
        this.requestQueue = Volley.newRequestQueue(context.getApplicationContext());
    }

    @Override
    public Response execute(Request request) throws IOException {
        final byte[][] resultHolder = { null };
        final IOException[] exceptionHolder = { null };
        final Object lock = new Object();

        String url = request.url();

        StringRequest stringRequest = new StringRequest(
                url,
                new Listener<String>() {
                    @Override
                    public void onResponse(String response) {
                        synchronized (lock) {
                            resultHolder[0] = response.getBytes();
                            lock.notify();
                        }
                    }
                },
                new com.android.volley.Response.ErrorListener() {
                    @Override
                    public void onErrorResponse(VolleyError error) {
                        synchronized (lock) {
                            exceptionHolder[0] = new IOException("Volley error: " + error.getMessage());
                            lock.notify();
                        }
                    }
                }
        );

        requestQueue.add(stringRequest);

        synchronized(lock) {
            try {
                lock.wait();
            } catch (InterruptedException e) {
                throw new IOException("Interrupted", e);
            }
        }

        if (exceptionHolder[0] != null) {
            throw exceptionHolder[0];
        }

        byte[] data = resultHolder[0];
        if (data == null) {
            throw new IOException("No data downloaded from " + url);
        }

        // Construct Response according to the version’s signature
        return new Response(
                200,                     // statusCode
                "",                      // reasonPhrase (if required)
                new HashMap<String, List<String>>(),  // headers
                "",                      // any extra (check version)
                new ByteArrayInputStream(data).toString()       // body stream or similar
        );
    }
}
