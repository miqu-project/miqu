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
import com.google.android.flexbox.FlexboxLayout;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;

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
        View durationCard = view.findViewById(R.id.duration_card);
        TextView bsDurationValue = view.findViewById(R.id.bs_duration_value);
        View categoryCard = view.findViewById(R.id.category_card);
        TextView bsCategoryValue = view.findViewById(R.id.bs_category_value);
        View metadataContainer = view.findViewById(R.id.metadata_container);
        TextView bsMetadataDetails = view.findViewById(R.id.bs_metadata_details);
        View tagsContainer = view.findViewById(R.id.tags_container);
        FlexboxLayout bsTagsFlexbox = view.findViewById(R.id.bs_tags_flexbox);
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
                bsUploadYear.setText("Date");
                bsUploadDateMonth.setText(publishedDateFull);
            }
        } else {
            bsUploadYear.setText("");
            bsUploadDateMonth.setText("");
        }

        // --- Duration ---
        String formattedDuration = formatDurationSeconds(result.optString("lengthSeconds", ""));
        if (TextUtils.isEmpty(formattedDuration)) {
            durationCard.setVisibility(View.GONE);
        } else {
            durationCard.setVisibility(View.VISIBLE);
            bsDurationValue.setText(formattedDuration);
        }

        // --- Category ---
        String category = result.optString("category", "").trim();
        if (TextUtils.isEmpty(category)) {
            categoryCard.setVisibility(View.GONE);
        } else {
            categoryCard.setVisibility(View.VISIBLE);
            bsCategoryValue.setText(category);
        }

        // --- Extended Metadata ---
        String metadataSummary = buildMetadataSummary(result);
        if (TextUtils.isEmpty(metadataSummary)) {
            metadataContainer.setVisibility(View.GONE);
        } else {
            metadataContainer.setVisibility(View.VISIBLE);
            bsMetadataDetails.setText(metadataSummary);
        }

        // --- Tags / Keywords ---
        populateTags(context, tagsContainer, bsTagsFlexbox, result.optString("keywords", ""));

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
            return isoDateString;
        }
    }

    private static String formatDurationSeconds(String rawSeconds) {
        if (TextUtils.isEmpty(rawSeconds)) return "";
        try {
            long totalSeconds = Long.parseLong(rawSeconds.trim());
            if (totalSeconds <= 0) return "";
            long hours = totalSeconds / 3600;
            long minutes = (totalSeconds % 3600) / 60;
            long seconds = totalSeconds % 60;
            if (hours > 0) {
                return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
            }
            return String.format(Locale.US, "%d:%02d", minutes, seconds);
        } catch (NumberFormatException e) {
            return rawSeconds;
        }
    }

    private static String buildMetadataSummary(JSONObject result) {
        StringBuilder sb = new StringBuilder();
        appendLine(sb, "Channel ID", result.optString("externalChannelId", ""));
        appendLine(sb, "Channel URL", result.optString("ownerProfileUrl", ""));
        appendLine(sb, "Video URL", result.optString("canonicalUrl", ""));
        appendLine(sb, "Captions", result.optString("captionLanguages", ""));

        int countriesCount = result.optInt("availableCountriesCount", 0);
        if (countriesCount > 0) {
            appendLine(sb, "Available In", countriesCount + " countries");
        }

        StringBuilder flags = new StringBuilder();
        if (result.optBoolean("isLiveContent", false)) flags.append("Live Content");
        if (result.optBoolean("isUnlisted", false)) {
            if (flags.length() > 0) flags.append(" • ");
            flags.append("Unlisted");
        }
        if (result.has("isFamilySafe")) {
            if (flags.length() > 0) flags.append(" • ");
            flags.append(result.optBoolean("isFamilySafe", true) ? "Family Safe" : "Age Restricted");
        }
        if (result.has("playableInEmbed")) {
            if (flags.length() > 0) flags.append(" • ");
            flags.append(result.optBoolean("playableInEmbed", true) ? "Embeddable" : "Embed Disabled");
        }
        appendLine(sb, "Flags", flags.toString());
        return sb.toString().trim();
    }

    private static void appendLine(StringBuilder sb, String label, String value) {
        if (TextUtils.isEmpty(value)) return;
        if (sb.length() > 0) sb.append("\n");
        sb.append(label).append(": ").append(value.trim());
    }

    private static void populateTags(Context context, View tagsContainer, FlexboxLayout flexbox, String keywordsRaw) {
        flexbox.removeAllViews();
        if (TextUtils.isEmpty(keywordsRaw)) {
            tagsContainer.setVisibility(View.GONE);
            return;
        }
        String[] tokens = keywordsRaw.split(",");
        int added = 0;
        int marginPx = (int) (4 * context.getResources().getDisplayMetrics().density);
        for (String token : tokens) {
            String tag = token.trim();
            if (tag.isEmpty()) continue;
            if (added >= 20) break;
            Chip chip = new Chip(context);
            chip.setText(tag);
            chip.setClickable(false);
            chip.setCheckable(false);
            chip.setEnsureMinTouchTargetSize(false);
            FlexboxLayout.LayoutParams params = new FlexboxLayout.LayoutParams(
                    FlexboxLayout.LayoutParams.WRAP_CONTENT,
                    FlexboxLayout.LayoutParams.WRAP_CONTENT
            );
            params.setMargins(0, 0, marginPx, marginPx);
            chip.setLayoutParams(params);
            flexbox.addView(chip);
            added++;
        }
        tagsContainer.setVisibility(added > 0 ? View.VISIBLE : View.GONE);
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
