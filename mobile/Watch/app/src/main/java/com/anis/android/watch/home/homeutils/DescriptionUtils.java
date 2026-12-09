package com.anis.android.watch.home.homeutils;

import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.AppCompatImageView;

import com.anis.android.watch.R;
import com.bumptech.glide.Glide;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;

import org.json.JSONObject;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

public class DescriptionUtils {
    private Context context;
    private LayoutInflater layoutInflater;

    public DescriptionUtils(Context context, LayoutInflater layoutInflater) {
        this.context = context;
        this.layoutInflater = layoutInflater;
    }

    public void updateSingleDescription(View rootView, JSONObject result, String channelThumb) {
        if (rootView == null || result == null) return;

        // --- Title ---
        TextView title = rootView.findViewById(R.id.titleTextView);
        title.setText(result.optString("title", ""));

        // --- Channel + Views + Date ---
        TextView channelViewAge = rootView.findViewById(R.id.channelViewAge);
        String viewCountRaw = result.optString("viewCount", "0");
        String publishDateRaw = result.optString("publishDate", "");
        String formattedViews = formatCount(viewCountRaw);
        String formattedDate = formatTimeAgo(publishDateRaw);
        channelViewAge.setText(formattedViews + " views • " + formattedDate);

        // --- Channel Thumbnail ---
        AppCompatImageView currentChannelImv = rootView.findViewById(R.id.currentChannelImv);
        if (TextUtils.isEmpty(channelThumb)) {
            currentChannelImv.setVisibility(View.GONE);
        } else {
            currentChannelImv.setVisibility(View.VISIBLE);
            Glide.with(context).load(channelThumb).circleCrop().into(currentChannelImv);
        }

        currentChannelImv.setOnClickListener(v ->
                Toast.makeText(context, result.optString("ownerProfileUrl", ""), Toast.LENGTH_LONG).show()
        );

        // --- Like Button ---
        MaterialButton likeButton = rootView.findViewById(R.id.like_button);
        likeButton.setText(formatCount(result.optString("likeCount", "0")));

        // --- Channel Name ---
        TextView channelName = rootView.findViewById(R.id.channelName);
        channelName.setText(result.optString("ownerChannelName", ""));

        // --- Share Button ---
        MaterialButton shareButton = rootView.findViewById(R.id.share_button);
        shareButton.setOnClickListener(v -> {
            String link = result.optString("canonicalUrl", "");
            if (TextUtils.isEmpty(link)) {
                Toast.makeText(context, "No link available to share.", Toast.LENGTH_SHORT).show();
                return;
            }

            String titleText = result.optString("title", "Watch this video!");
            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("text/plain");
            shareIntent.putExtra(Intent.EXTRA_SUBJECT, titleText);
            shareIntent.putExtra(Intent.EXTRA_TEXT, titleText + "\n" + link);

            Intent chooser = Intent.createChooser(shareIntent, "Share video via...");
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            try {
                context.startActivity(chooser);
            } catch (Exception e) {
                Toast.makeText(context, "No app available to share.", Toast.LENGTH_SHORT).show();
            }
        });

        // --- More Button ---
        TextView moreButton = rootView.findViewById(R.id.more_button);
        moreButton.setOnClickListener(v -> showMoreDescription(context, result, channelThumb));
    }

    private void showMoreDescription(Context context, JSONObject result, String channelThumb) {
        BottomSheetDialog bottomSheetDialog = new BottomSheetDialog(context);
        View view = layoutInflater.inflate(R.layout.dialog_description_bottom, null);

        // --- Views ---
        TextView bsTitleTV = view.findViewById(R.id.bs_title);
        TextView bsChannelName = view.findViewById(R.id.bs_chanell_name);
        AppCompatImageView bsChannelThumb = view.findViewById(R.id.bs_channel_thumb);
        TextView bsLikeCount = view.findViewById(R.id.bs_likes_count);
        TextView bsViewCount = view.findViewById(R.id.bs_views_count);
        TextView bsUploadDateMonth = view.findViewById(R.id.bs_upload_date_month);
        TextView bsUploadYear = view.findViewById(R.id.bs_upload_year);
        TextView bsOtherDetails = view.findViewById(R.id.other_details);
        View othersContainer = view.findViewById(R.id.others_container);
        AppCompatImageView closeBtn = view.findViewById(R.id.close_bs_button);

        // --- Safe setting ---
        bsTitleTV.setText(result.optString("title", ""));
        bsChannelName.setText(result.optString("ownerChannelName", ""));
        bsLikeCount.setText(formatCount(result.optString("likeCount", "0")));

        // View count formatting
        String viewCountStr = result.optString("viewCount", "0");
        try {
            long viewCount = Long.parseLong(viewCountStr);
            bsViewCount.setText(String.format(Locale.US, "%,d", viewCount));
        } catch (NumberFormatException e) {
            bsViewCount.setText(viewCountStr);
        }

        // Description + hide container if empty
        String description = result.optString("description", "");
        if (TextUtils.isEmpty(description.trim())) {
            othersContainer.setVisibility(View.GONE);
        } else {
            othersContainer.setVisibility(View.VISIBLE);
            bsOtherDetails.setText(description);
        }

        // --- Publish Date ---
        String publishedDateFull = result.optString("publishDate", "");
        if (!TextUtils.isEmpty(publishedDateFull)) {
            Date date = parseDateSafe(publishedDateFull);
            if (date != null) {
                SimpleDateFormat yearFormat = new SimpleDateFormat("yyyy", Locale.US);
                SimpleDateFormat monthDayFormat = new SimpleDateFormat("MMM dd", Locale.US);
                bsUploadYear.setText(yearFormat.format(date));
                bsUploadDateMonth.setText(monthDayFormat.format(date));
            } else {
                bsUploadYear.setText("");
                bsUploadDateMonth.setText("");
            }
        } else {
            bsUploadYear.setText("");
            bsUploadDateMonth.setText("");
        }

        // --- Channel Thumb ---
        if (!TextUtils.isEmpty(channelThumb)) {
            bsChannelThumb.setVisibility(View.VISIBLE);
            Glide.with(context).load(channelThumb).circleCrop().into(bsChannelThumb);
        } else {
            bsChannelThumb.setVisibility(View.GONE);
        }

        // --- Close Button ---
        closeBtn.setOnClickListener(v -> bottomSheetDialog.dismiss());

        bottomSheetDialog.setContentView(view);
        bottomSheetDialog.show();
    }

    // --- Helpers ---
    private static String formatCount(String countRaw) {
        try {
            long count = Long.parseLong(countRaw);
            if (count >= 1_000_000_000) return String.format(Locale.US, "%.1fB", count / 1_000_000_000.0);
            if (count >= 1_000_000) return String.format(Locale.US, "%.1fM", count / 1_000_000.0);
            if (count >= 1_000) return String.format(Locale.US, "%.1fK", count / 1_000.0);
            return String.valueOf(count);
        } catch (NumberFormatException e) {
            return countRaw;
        }
    }

    private static String formatTimeAgo(String isoDateString) {
        if (TextUtils.isEmpty(isoDateString)) return "";
        try {
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);
            Date date = sdf.parse(isoDateString);
            if (date == null) return "";

            long diffMillis = System.currentTimeMillis() - date.getTime();
            long diffDays = TimeUnit.MILLISECONDS.toDays(diffMillis);

            if (diffDays < 1) return "today";
            if (diffDays < 30) return diffDays + " days ago";
            if (diffDays < 365) return (diffDays / 30) + " months ago";
            return (diffDays / 365) + " years ago";

        } catch (ParseException e) {
            return "";
        }
    }

    private static Date parseDateSafe(String isoDateString) {
        try {
            SimpleDateFormat inputFormat = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);
            return inputFormat.parse(isoDateString);
        } catch (ParseException e) {
            try {
                SimpleDateFormat fallbackFormat = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US);
                return fallbackFormat.parse(isoDateString);
            } catch (ParseException ignored) {
                return null;
            }
        }
    }
}
