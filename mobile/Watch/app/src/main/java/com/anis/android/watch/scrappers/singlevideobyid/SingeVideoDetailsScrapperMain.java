package com.anis.android.watch.scrappers.singlevideobyid;

import android.content.Context;
import org.json.JSONObject;

public class SingeVideoDetailsScrapperMain {
    private final OnSingleScrapCompleteListener listener;
    public SingeVideoDetailsScrapperMain(OnSingleScrapCompleteListener listener) {
        this.listener = listener;
    }
    public interface OnSingleScrapCompleteListener {
        void onScrapSuccess(JSONObject result);
        void onScrapError(Exception e);
    }

    public  void StartScrapping (Context context, JSONObject innerTubeContext, String apikey, String videoId){

        HttpPostSingleVideo.fetchVideoDetails(context, apikey,videoId,  innerTubeContext, new HttpPostSingleVideo.SingleVideoDetailsCallback() {
            @Override
            public void onSuccess(JSONObject videoDetails) {
                JSONObject result = ParserSingleVideo.extractDetails(videoDetails);
                if (listener != null) listener.onScrapSuccess(result);
            }
            @Override
            public void onError(Exception error) {
                if (listener != null) listener.onScrapError(error);

            }
        });
    }



}
