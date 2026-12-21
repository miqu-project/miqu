package com.anis.android.watch.home.homeutils;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.AppCompatImageView;

import com.anis.android.watch.R;
import com.anis.android.watch.pipes.PipeMetadataHelper;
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
        updateSingleDescription(rootView, result, channelThumb, true, null);
    }

    public void updateSingleDescription(
            View rootView,
            JSONObject result,
            String channelThumb,
            boolean showLikeButton,
            View.OnClickListener moreClickOverride
    ) {
        if (rootView == null || result == null) return;

        // --- Title (with inline 'more' at the end) ---
        TextView title = rootView.findViewById(R.id.titleTextView);
        String rawTitle = result.optString("title", "").trim();
        View.OnClickListener resolvedMoreClick = moreClickOverride != null
                ? moreClickOverride
                : v -> showMoreDescription(context, result, channelThumb);
        setTitleWithInlineMore(title, rawTitle, resolvedMoreClick);

        // --- Channel + Views + Date + Quality/Status ---
        TextView channelViewAge = rootView.findViewById(R.id.channelViewAge);
        String viewCountRaw = PipeMetadataHelper.normalizeViewCountText(result.optString("viewCount", ""));
        String publishDateRaw = result.optString("publishDate", "");
        String formattedViews = formatCount(viewCountRaw);
        String formattedDate = formatTimeAgo(publishDateRaw);
        StringBuilder subtitleSb = new StringBuilder();
        if (!TextUtils.isEmpty(formattedViews)) {
            subtitleSb.append(formattedViews).append(" views");
        }
        if (result.optBoolean("isLive", false)) {
            if (subtitleSb.length() > 0) subtitleSb.append(" • ");
            subtitleSb.append("LIVE");
        } else if (result.optBoolean("isUpcoming", false)) {
            if (subtitleSb.length() > 0) subtitleSb.append(" • ");
            subtitleSb.append("Upcoming");
        } else if (!TextUtils.isEmpty(formattedDate)) {
            if (subtitleSb.length() > 0) subtitleSb.append(" • ");
            subtitleSb.append(formattedDate);
        }
        String qualityBadge = formatQualityLabel(result);
        if (!TextUtils.isEmpty(qualityBadge)) {
            if (subtitleSb.length() > 0) subtitleSb.append(" • ");
            subtitleSb.append(qualityBadge);
        }
        if (result.optBoolean("isShortsEligible", false)) {
            if (subtitleSb.length() > 0) subtitleSb.append(" • ");
            subtitleSb.append("Shorts");
        }
        channelViewAge.setText(subtitleSb.toString());

        // --- Channel Thumbnail ---
        AppCompatImageView currentChannelImv = rootView.findViewById(R.id.currentChannelImv);
        if (TextUtils.isEmpty(channelThumb)) {
            currentChannelImv.setVisibility(View.GONE);
        } else {
            currentChannelImv.setVisibility(View.VISIBLE);
            Glide.with(context).load(channelThumb).circleCrop().into(currentChannelImv);
        }

        currentChannelImv.setOnClickListener(v -> {
            String profileUrl = result.optString("ownerProfileUrl", "");
            if (TextUtils.isEmpty(profileUrl)) return;
            try {
                Intent viewIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(profileUrl));
                viewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(viewIntent);
            } catch (Exception e) {
                Toast.makeText(context, profileUrl, Toast.LENGTH_LONG).show();
            }
        });

        // --- Like Button ---
        MaterialButton likeButton = rootView.findViewById(R.id.like_button);
        if (showLikeButton && PipeMetadataHelper.hasUsableLikes(result)) {
            likeButton.setVisibility(View.VISIBLE);
            likeButton.setText(formatCount(result.optString("likeCount", "")));
        } else {
            likeButton.setVisibility(View.GONE);
        }

        // --- Channel Name ---
        TextView channelName = rootView.findViewById(R.id.channelName);
        channelName.setText(result.optString("ownerChannelName", ""));

        // --- Share Button ---
        View shareButton = rootView.findViewById(R.id.share_button);
        if (shareButton != null) {
            shareButton.setOnClickListener(v -> shareVideo(result));
        }

        // --- Bookmark Button ---
        View bookmarkButton = rootView.findViewById(R.id.bookmark_button);
        if (bookmarkButton != null) {
            String vId = result.optString("videoId", "");
            if (TextUtils.isEmpty(vId)) {
                String canon = result.optString("canonicalUrl", "");
                int idx = canon.indexOf("v=");
                if (idx >= 0) {
                    vId = canon.substring(idx + 2);
                    int amp = vId.indexOf('&');
                    if (amp > 0) vId = vId.substring(0, amp);
                }
            }
            final String finalVid = vId;
            if (bookmarkButton instanceof android.widget.ImageView) {
                boolean saved = new com.anis.android.watch.playlist.PlaylistManager(context).isInAnyPlaylist(finalVid);
                ((android.widget.ImageView) bookmarkButton).setImageResource(
                        saved ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark_border);
            }
            bookmarkButton.setOnClickListener(v -> {
                com.anis.android.watch.playlist.PlaylistItem item = new com.anis.android.watch.playlist.PlaylistItem(
                        finalVid,
                        result.optString("title", ""),
                        result.optString("thumbnailUrl", ""),
                        result.optString("ownerChannelName", ""),
                        result.optString("channelThumbnail", ""),
                        result.optString("lengthText", ""),
                        result.optString("viewCount", ""),
                        result.optBoolean("isShortsEligible", false) || result.optBoolean("isReel", false)
                );
                BookmarkActionsHelper.show(context, item, () -> {
                    if (bookmarkButton instanceof android.widget.ImageView) {
                        boolean nowSaved = new com.anis.android.watch.playlist.PlaylistManager(context).isInAnyPlaylist(finalVid);
                        ((android.widget.ImageView) bookmarkButton).setImageResource(
                                nowSaved ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark_border);
                    }
                });
            });
        }

        // --- Three-dot Actions Menu ---
        View moreMenuButton = rootView.findViewById(R.id.player_more_menu_button);
        if (moreMenuButton != null) {
            moreMenuButton.setOnClickListener(v -> {
                androidx.appcompat.widget.PopupMenu popup =
                        new androidx.appcompat.widget.PopupMenu(context, v);
                popup.getMenu().add(0, 1, 0, "Copy link");
                popup.getMenu().add(0, 2, 1, "Open in YouTube");
                popup.getMenu().add(0, 3, 2, "Video details");
                popup.setOnMenuItemClickListener(item -> {
                    String link = result.optString("canonicalUrl", "");
                    int itemId = item.getItemId();
                    if (itemId == 1) {
                        if (TextUtils.isEmpty(link)) {
                            Toast.makeText(context, "No link available.", Toast.LENGTH_SHORT).show();
                        } else {
                            android.content.ClipboardManager cm =
                                    (android.content.ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("Video URL", link));
                                Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show();
                            }
                        }
                        return true;
                    } else if (itemId == 2) {
                        if (TextUtils.isEmpty(link)) {
                            Toast.makeText(context, "No link available.", Toast.LENGTH_SHORT).show();
                        } else {
                            try {
                                Intent openIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
                                openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                context.startActivity(openIntent);
                            } catch (Exception e) {
                                Toast.makeText(context, "No app available to open link.", Toast.LENGTH_SHORT).show();
                            }
                        }
                        return true;
                    } else if (itemId == 3) {
                        if (moreClickOverride != null) {
                            moreClickOverride.onClick(v);
                        } else {
                            showMoreDescription(context, result, channelThumb);
                        }
                        return true;
                    }
                    return false;
                });
                popup.show();
            });
        }

        // --- More Button (kept hidden; inline 'more' now sits at the end of titleTextView) ---
        TextView moreButton = rootView.findViewById(R.id.more_button);
        if (moreButton != null) {
            moreButton.setText("more");
            moreButton.setEnabled(true);
            moreButton.setVisibility(View.GONE);
            moreButton.setOnClickListener(resolvedMoreClick);
        }
    }

    private void setTitleWithInlineMore(TextView titleView, String rawTitle, View.OnClickListener moreClick) {
        if (titleView == null) return;
        final String safeTitle = rawTitle == null ? "" : rawTitle.trim();
        final String suffix = "  more";
        titleView.setHighlightColor(android.graphics.Color.TRANSPARENT);
        titleView.setMovementMethod(null);
        titleView.setOnClickListener(moreClick);

        if (safeTitle.isEmpty()) {
            titleView.setText(buildMoreSpan("", suffix, titleView));
            return;
        }

        titleView.setText(buildMoreSpan(safeTitle, suffix, titleView));
        titleView.post(() -> {
            android.text.Layout layout = titleView.getLayout();
            if (layout == null) return;
            int maxLines = titleView.getMaxLines();
            if (maxLines <= 0 || layout.getLineCount() < maxLines) return;
            int lastLine = maxLines - 1;
            int lineEnd = layout.getLineEnd(lastLine);
            int fullLen = safeTitle.length() + suffix.length();
            if (layout.getEllipsisCount(lastLine) <= 0 && lineEnd >= fullLen) return;

            // Trim title text until "…  more" fits cleanly on the last allowed line
            int maxTitleChars = Math.max(0, Math.min(safeTitle.length(), lineEnd - suffix.length() - 2));
            String candidate = safeTitle.substring(0, maxTitleChars).trim() + "…";
            while (maxTitleChars > 0) {
                CharSequence spanned = buildMoreSpan(candidate, suffix, titleView);
                titleView.setText(spanned);
                android.text.Layout updated = titleView.getLayout();
                if (updated == null || updated.getLineCount() <= maxLines
                        && (updated.getLineCount() < maxLines || updated.getEllipsisCount(maxLines - 1) == 0)) {
                    break;
                }
                maxTitleChars -= 3;
                candidate = maxTitleChars > 0 ? safeTitle.substring(0, maxTitleChars).trim() + "…" : "…";
            }
        });
    }

    private CharSequence buildMoreSpan(String prefix, String suffix, TextView titleView) {
        android.text.SpannableStringBuilder ssb = new android.text.SpannableStringBuilder(prefix);
        int start = ssb.length();
        ssb.append(suffix);
        int end = ssb.length();
        int baseColor = titleView.getCurrentTextColor();
        int mutedColor = android.graphics.Color.argb(
                185,
                android.graphics.Color.red(baseColor),
                android.graphics.Color.green(baseColor),
                android.graphics.Color.blue(baseColor));
        ssb.setSpan(new android.text.style.ForegroundColorSpan(mutedColor), start, end,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ssb.setSpan(new android.text.style.RelativeSizeSpan(0.72f), start, end,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return ssb;
    }

    private void shareVideo(JSONObject result) {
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
    }

    public void showMoreDescription(Context context, JSONObject result, String channelThumb) {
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
        View qualityCard = view.findViewById(R.id.quality_card);
        TextView bsQualityValue = view.findViewById(R.id.bs_quality_value);
        View metadataContainer = view.findViewById(R.id.metadata_container);
        TextView bsMetadataDetails = view.findViewById(R.id.bs_metadata_details);
        View tagsContainer = view.findViewById(R.id.tags_container);
        FlexboxLayout bsTagsFlexbox = view.findViewById(R.id.bs_tags_flexbox);
        AppCompatImageView closeBtn = view.findViewById(R.id.close_bs_button);

        // --- Safe setting ---
        bsTitleTV.setText(result.optString("title", ""));
        bsChannelName.setText(result.optString("ownerChannelName", ""));

        View likesCard = view.findViewById(R.id.likes_card);
        if (PipeMetadataHelper.hasUsableLikes(result)) {
            if (likesCard != null) likesCard.setVisibility(View.VISIBLE);
            bsLikeCount.setText(formatCount(result.optString("likeCount", "")));
        } else if (likesCard != null) {
            likesCard.setVisibility(View.GONE);
        }

        // View count formatting
        View viewsCard = view.findViewById(R.id.views_card);
        String viewCountStr = PipeMetadataHelper.normalizeViewCountText(result.optString("viewCount", ""));
        if (TextUtils.isEmpty(viewCountStr)) {
            if (viewsCard != null) viewsCard.setVisibility(View.GONE);
        } else {
            if (viewsCard != null) viewsCard.setVisibility(View.VISIBLE);
            try {
                long viewCount = Long.parseLong(viewCountStr);
                bsViewCount.setText(String.format(Locale.US, "%,d", viewCount));
            } catch (NumberFormatException e) {
                bsViewCount.setText(viewCountStr);
            }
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
            formattedDuration = result.optString("displayDuration", "").trim();
        }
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

        // --- Max Quality ---
        String qualityLabel = formatQualityLabel(result);
        if (TextUtils.isEmpty(qualityLabel)) {
            qualityCard.setVisibility(View.GONE);
        } else {
            qualityCard.setVisibility(View.VISIBLE);
            bsQualityValue.setText(qualityLabel);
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

    private static String formatQualityLabel(JSONObject result) {
        String maxQuality = result.optString("maxVideoQuality", "").trim();
        if (TextUtils.isEmpty(maxQuality)) return "";
        if (result.optBoolean("isHdr", false) && !maxQuality.toUpperCase(Locale.US).contains("HDR")) {
            return maxQuality + " HDR";
        }
        return maxQuality;
    }

    private static String buildMetadataSummary(JSONObject result) {
        StringBuilder sb = new StringBuilder();
        appendLine(sb, "Video ID", result.optString("videoId", ""));
        appendLine(sb, "Channel ID", result.optString("externalChannelId", ""));
        appendLine(sb, "Channel URL", result.optString("ownerProfileUrl", ""));
        appendLine(sb, "Video URL", result.optString("canonicalUrl", ""));
        appendLine(sb, "Thumbnail", result.optString("thumbnailUrl", ""));

        String publishDate = result.optString("publishDate", "").trim();
        String uploadDate = result.optString("uploadDate", "").trim();
        if (!TextUtils.isEmpty(uploadDate) && !uploadDate.equals(publishDate)) {
            appendLine(sb, "Uploaded", uploadDate);
        }

        String playStatus = result.optString("playabilityStatus", "").trim();
        String playReason = result.optString("playabilityReason", "").trim();
        if ((!TextUtils.isEmpty(playStatus) && !"OK".equalsIgnoreCase(playStatus))
                || !TextUtils.isEmpty(playReason)) {
            String playValue = !TextUtils.isEmpty(playStatus) && !TextUtils.isEmpty(playReason)
                    ? playStatus + " — " + playReason
                    : (!TextUtils.isEmpty(playStatus) ? playStatus : playReason);
            appendLine(sb, "Playability", playValue);
        }

        appendLine(sb, "Live Broadcast", buildLiveSummary(result));
        appendLine(sb, "Video Streams", buildVideoStreamSummary(result));
        appendLine(sb, "Audio", buildAudioSummary(result));
        appendLine(sb, "Streaming", buildStreamingTransportSummary(result));
        appendLine(sb, "Captions", buildCaptionsSummary(result));

        String embedUrl = result.optString("embedUrl", "").trim();
        int embedW = result.optInt("embedWidth", 0);
        int embedH = result.optInt("embedHeight", 0);
        if (!TextUtils.isEmpty(embedUrl) || (embedW > 0 && embedH > 0)) {
            String dims = (embedW > 0 && embedH > 0) ? (embedW + "x" + embedH) : "";
            String embedSummary = (!TextUtils.isEmpty(dims) && !TextUtils.isEmpty(embedUrl))
                    ? dims + " • " + embedUrl
                    : (!TextUtils.isEmpty(dims) ? dims : embedUrl);
            appendLine(sb, "Embed", embedSummary);
        }

        int countriesCount = result.optInt("availableCountriesCount", 0);
        if (countriesCount > 0) {
            appendLine(sb, "Available In", countriesCount + " countries");
        }

        appendLine(sb, "Flags", buildFlagsSummary(result));
        appendLine(sb, "Endscreen", result.optString("endscreenTitles", ""));
        return sb.toString().trim();
    }

    private static String buildLiveSummary(JSONObject result) {
        StringBuilder live = new StringBuilder();
        if (result.optBoolean("isLive", false)) {
            live.append("Live Now");
        } else if (result.optBoolean("isUpcoming", false)) {
            live.append("Upcoming");
        }
        String start = result.optString("liveStartTimestamp", "").trim();
        String end = result.optString("liveEndTimestamp", "").trim();
        if (!TextUtils.isEmpty(start)) {
            if (live.length() > 0) live.append(" • ");
            live.append("Start ").append(start);
        }
        if (!TextUtils.isEmpty(end)) {
            if (live.length() > 0) live.append(" • ");
            live.append("End ").append(end);
        }
        return live.toString();
    }

    private static String buildVideoStreamSummary(JSONObject result) {
        StringBuilder video = new StringBuilder();
        String quality = formatQualityLabel(result);
        if (!TextUtils.isEmpty(quality)) video.append(quality);
        int maxFps = result.optInt("maxFps", 0);
        if (maxFps > 0 && (TextUtils.isEmpty(quality) || !quality.contains(String.valueOf(maxFps)))) {
            if (video.length() > 0) video.append(" • ");
            video.append(maxFps).append(" fps");
        }
        String codecs = result.optString("videoCodecs", "").trim();
        if (!TextUtils.isEmpty(codecs)) {
            if (video.length() > 0) video.append(" • ");
            video.append(codecs);
        }
        return video.toString();
    }

    private static String buildAudioSummary(JSONObject result) {
        StringBuilder audio = new StringBuilder();
        String codecs = result.optString("audioCodecs", "").trim();
        if (!TextUtils.isEmpty(codecs)) audio.append(codecs);
        int kbps = result.optInt("maxAudioBitrateKbps", 0);
        if (kbps > 0) {
            if (audio.length() > 0) audio.append(" • ");
            audio.append(kbps).append(" kbps");
        }
        String sampleRate = result.optString("audioSampleRate", "").trim();
        if (!TextUtils.isEmpty(sampleRate)) {
            if (audio.length() > 0) audio.append(" • ");
            audio.append(sampleRate).append(" Hz");
        }
        int channels = result.optInt("audioChannels", 0);
        if (channels > 0) {
            if (audio.length() > 0) audio.append(" • ");
            audio.append(channels == 2 ? "Stereo" : (channels == 1 ? "Mono" : channels + "ch"));
        }
        String loudness = result.optString("loudnessDb", "").trim();
        if (!TextUtils.isEmpty(loudness)) {
            if (audio.length() > 0) audio.append(" • ");
            audio.append(loudness).append(" dB loudness");
        }
        return audio.toString();
    }

    private static String buildStreamingTransportSummary(JSONObject result) {
        StringBuilder streaming = new StringBuilder();
        if (result.optBoolean("hasDashManifest", false)) streaming.append("DASH");
        if (result.optBoolean("hasHlsManifest", false)) {
            if (streaming.length() > 0) streaming.append(", ");
            streaming.append("HLS");
        }
        if (!TextUtils.isEmpty(result.optString("serverAbrStreamingUrl", ""))) {
            if (streaming.length() > 0) streaming.append(", ");
            streaming.append("Server ABR");
        }
        int formatCount = result.optInt("formatCount", 0);
        if (formatCount > 0) {
            if (streaming.length() > 0) streaming.append(" • ");
            streaming.append(formatCount).append(" formats");
        }
        String expires = result.optString("streamExpiresInSeconds", "").trim();
        if (!TextUtils.isEmpty(expires)) {
            if (streaming.length() > 0) streaming.append(" • ");
            streaming.append("TTL ").append(expires).append("s");
        }
        return streaming.toString();
    }

    private static String buildCaptionsSummary(JSONObject result) {
        String langs = result.optString("captionLanguages", "").trim();
        if (TextUtils.isEmpty(langs)) return "";
        StringBuilder captions = new StringBuilder(langs);
        boolean manual = result.optBoolean("hasManualCaptions", false);
        boolean auto = result.optBoolean("hasAutoCaptions", false);
        int transCount = result.optInt("translationLanguagesCount", 0);
        StringBuilder details = new StringBuilder();
        if (manual && auto) {
            details.append("Manual & Auto");
        } else if (manual) {
            details.append("Manual");
        } else if (auto) {
            details.append("Auto-generated");
        }
        if (transCount > 0) {
            if (details.length() > 0) details.append(" • ");
            details.append(transCount).append(" translatable");
        }
        if (details.length() > 0) {
            captions.append(" (").append(details).append(")");
        }
        return captions.toString();
    }

    private static String buildFlagsSummary(JSONObject result) {
        StringBuilder flags = new StringBuilder();
        appendFlag(flags, result.optBoolean("isLiveContent", false), "Live Content");
        appendFlag(flags, result.optBoolean("isShortsEligible", false), "Shorts Eligible");
        appendFlag(flags, result.optBoolean("isUnlisted", false), "Unlisted");
        appendFlag(flags, result.optBoolean("isPrivate", false), "Private");
        appendFlag(flags, result.optBoolean("hasYpcMetadata", false), "Paid / YPC");
        appendFlag(flags, result.optBoolean("hasStoryboard", false), "Storyboard");
        if (result.has("isFamilySafe")) {
            appendFlag(flags, true, result.optBoolean("isFamilySafe", true) ? "Family Safe" : "Age Restricted");
        }
        if (result.has("playableInEmbed")) {
            appendFlag(flags, true, result.optBoolean("playableInEmbed", true) ? "Embeddable" : "Embed Disabled");
        }
        if (result.has("allowRatings") && !result.optBoolean("allowRatings", true)) {
            appendFlag(flags, true, "Ratings Disabled");
        }
        if (result.has("isCrawlable") && !result.optBoolean("isCrawlable", true)) {
            appendFlag(flags, true, "Not Crawlable");
        }
        return flags.toString();
    }

    private static void appendFlag(StringBuilder flags, boolean condition, String label) {
        if (!condition) return;
        if (flags.length() > 0) flags.append(" • ");
        flags.append(label);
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
