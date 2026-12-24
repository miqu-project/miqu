package com.miqu.android.thalamus.search;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.text.LineBreaker;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.format.Formatter;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.StyleSpan;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.webkit.MimeTypeMap;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.annotation.LayoutRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.ListPopupWindow;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.widget.ImageViewCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.textview.MaterialTextView;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.assistant.command.AppLauncher;
import com.miqu.android.thalamus.assistant.command.AssistantActionHelper;
import com.miqu.android.thalamus.core.CoreUtils;
import com.miqu.android.thalamus.location.LocationFeatureHelper;
import com.miqu.android.thalamus.settings.SettingsActivity;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Renders unified local search suggestions and executes tap/long-press actions.
 */
public class SuggestionAdapter extends RecyclerView.Adapter<SuggestionAdapter.SuggestionViewHolder> {

    private static final int DIRECT_CALL_PERMISSION_REQUEST_CODE = 666;

    public interface OnSuggestionExecutedListener {
        void onSuggestionExecuted(@NonNull Suggestion suggestion);
    }

    static class SuggestionViewHolder extends RecyclerView.ViewHolder {
        final MaterialTextView suggestionText;
        final ShapeableImageView suggestionIcon;
        @Nullable final View suggestionIconContainer;
        @Nullable final MaterialTextView suggestionSubtitle;
        @Nullable final ImageView suggestionActionIcon;

        SuggestionViewHolder(@NonNull View itemView) {
            super(itemView);
            suggestionText = itemView.findViewById(R.id.suggestion_text);
            suggestionIcon = itemView.findViewById(R.id.suggestion_icon);
            suggestionIconContainer = itemView.findViewById(R.id.suggestion_icon_container);
            suggestionSubtitle = itemView.findViewById(R.id.suggestion_subtitle);
            suggestionActionIcon = itemView.findViewById(R.id.suggestion_action_icon);
        }
    }

    private final Activity activity;
    private final List<Suggestion> suggestions;
    @LayoutRes private final int itemLayoutRes;
    @Nullable private final OnSuggestionExecutedListener executedListener;

    public SuggestionAdapter(
            @NonNull Activity activity,
            @NonNull List<Suggestion> suggestions,
            @LayoutRes int itemLayoutRes,
            @Nullable OnSuggestionExecutedListener executedListener) {
        this.activity = activity;
        this.suggestions = suggestions;
        this.itemLayoutRes = itemLayoutRes;
        this.executedListener = executedListener;
    }

    @NonNull
    @Override
    public SuggestionViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(activity).inflate(itemLayoutRes, parent, false);
        return new SuggestionViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull SuggestionViewHolder holder, int position) {
        Suggestion suggestion = suggestions.get(position);
        holder.suggestionIcon.setImageDrawable(suggestion.getIconDrawable());

        if (holder.suggestionSubtitle != null) {
            bindModernRow(holder, suggestion);
        } else {
            bindLegacyRow(holder, suggestion);
        }

        holder.itemView.setOnLongClickListener(v -> {
            hideKeyboard();
            showPopupWindow(holder.itemView, suggestion);
            return true;
        });
        holder.itemView.setOnClickListener(v -> handleRowClick(holder, suggestion));
    }

    @Override
    public int getItemCount() {
        return suggestions.size();
    }

    // -------------------------------------------------------------------------
    // Row Binding
    // -------------------------------------------------------------------------

    private void bindModernRow(@NonNull SuggestionViewHolder holder, @NonNull Suggestion suggestion) {
        String title = suggestion.getText();
        String subtitle = null;
        int actionIconRes = R.drawable.ic_chevron_right;

        switch (suggestion.getType()) {
            case APP:
                subtitle = "Open app";
                break;
            case CONTACT:
                subtitle = "Contact";
                break;
            case FILE:
                subtitle = suggestion.getAddress();
                break;
            case MESSAGE:
                title = suggestion.getAddress() != null ? suggestion.getAddress() : "Message";
                subtitle = suggestion.getMessageBody();
                break;
            case PHONE_NUMBER:
                subtitle = "Tap to call";
                actionIconRes = R.drawable.ic_phone;
                break;
            case MATH_RESULT:
                subtitle = "Tap to copy result";
                actionIconRes = R.drawable.ic_copy;
                break;
            case WEB_SEARCH:
                title = "Search the web";
                subtitle = suggestion.getAddress();
                break;
            case CUSTOM_PREDEFINED_SUGGESTION:
                subtitle = null;
                break;
        }

        holder.suggestionText.setText(title);
        if (subtitle != null && !subtitle.isEmpty()) {
            holder.suggestionSubtitle.setText(subtitle);
            holder.suggestionSubtitle.setVisibility(View.VISIBLE);
        } else {
            holder.suggestionSubtitle.setVisibility(View.GONE);
        }
        if (holder.suggestionActionIcon != null) {
            holder.suggestionActionIcon.setImageResource(actionIconRes);
        }
        styleModernIcon(holder, suggestion);
    }

    private void bindLegacyRow(@NonNull SuggestionViewHolder holder, @NonNull Suggestion suggestion) {
        if (suggestion.getType() == SuggestionType.MESSAGE) {
            String address = suggestion.getAddress();
            String messageBody = suggestion.getMessageBody();
            SpannableString displayText = new SpannableString(address + "\n" + messageBody);
            displayText.setSpan(new StyleSpan(Typeface.BOLD), 0, address.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            displayText.setSpan(new StyleSpan(Typeface.NORMAL), address.length() + 1, displayText.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            holder.suggestionText.setText(displayText);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                holder.suggestionText.setJustificationMode(LineBreaker.JUSTIFICATION_MODE_INTER_WORD);
            }
        } else if (suggestion.getType() == SuggestionType.FILE) {
            String name = suggestion.getText();
            String path = suggestion.getAddress();
            SpannableString displayText = new SpannableString(name + "\n" + path);
            displayText.setSpan(new AbsoluteSizeSpan(10, true), name.length() + 1, displayText.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            holder.suggestionText.setText(displayText);
        } else {
            holder.suggestionText.setText(suggestion.getText());
        }
    }

    private void styleModernIcon(@NonNull SuggestionViewHolder holder, @NonNull Suggestion suggestion) {
        if (holder.suggestionIconContainer == null) {
            return;
        }
        if (suggestion.isBadgeIcon()) {
            int bgAttr;
            int fgAttr;
            switch (suggestion.getType()) {
                case CONTACT:
                    bgAttr = com.google.android.material.R.attr.colorPrimaryContainer;
                    fgAttr = com.google.android.material.R.attr.colorOnPrimaryContainer;
                    break;
                case MESSAGE:
                    bgAttr = com.google.android.material.R.attr.colorTertiaryContainer;
                    fgAttr = com.google.android.material.R.attr.colorOnTertiaryContainer;
                    break;
                default:
                    bgAttr = com.google.android.material.R.attr.colorSecondaryContainer;
                    fgAttr = com.google.android.material.R.attr.colorOnSecondaryContainer;
                    break;
            }
            int bgColor = MaterialColors.getColor(holder.itemView, bgAttr);
            int fgColor = MaterialColors.getColor(holder.itemView, fgAttr);
            int pad = Math.round(9 * holder.itemView.getResources().getDisplayMetrics().density);

            holder.suggestionIconContainer.setBackgroundResource(R.drawable.bg_suggestion_icon_badge);
            holder.suggestionIconContainer.setBackgroundTintList(ColorStateList.valueOf(bgColor));
            holder.suggestionIcon.setPadding(pad, pad, pad, pad);
            holder.suggestionIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            ImageViewCompat.setImageTintList(holder.suggestionIcon, ColorStateList.valueOf(fgColor));
        } else {
            holder.suggestionIconContainer.setBackground(null);
            holder.suggestionIconContainer.setBackgroundTintList(null);
            holder.suggestionIcon.setPadding(0, 0, 0, 0);
            holder.suggestionIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            ImageViewCompat.setImageTintList(holder.suggestionIcon, null);
        }
    }

    // -------------------------------------------------------------------------
    // Click & Long-Press Actions
    // -------------------------------------------------------------------------

    private void handleRowClick(@NonNull SuggestionViewHolder holder, @NonNull Suggestion suggestion) {
        switch (suggestion.getType()) {
            case APP:
                AppLauncher.launchByExactLabel(activity, suggestion.getText());
                break;
            case CONTACT:
                showContactDetails(suggestion);
                break;
            case MESSAGE:
                showMessage(suggestion);
                break;
            case FILE:
                openFile(suggestion.getAddress());
                break;
            case PHONE_NUMBER:
                callNumber(suggestion.getAddress());
                break;
            case MATH_RESULT:
                if (suggestion.getAddress() != null) {
                    CoreUtils.copyToClipboard(activity, "Math", suggestion.getAddress(), false);
                    Toast.makeText(activity, "Copied " + suggestion.getAddress(), Toast.LENGTH_SHORT).show();
                }
                break;
            case WEB_SEARCH:
                // Handled by executedListener in VoicePlateActivity.
                break;
            case CUSTOM_PREDEFINED_SUGGESTION:
                String text = suggestion.getText();
                if ("sunset time".equals(text) || "sunrise time".equals(text)) {
                    String result = LocationFeatureHelper.formatSunQueryResponse(
                            activity, "sunrise time".equals(text), "sunset time".equals(text));
                    if (result == null) {
                        promptConfigureLocation();
                    } else {
                        holder.suggestionText.setText(result);
                    }
                } else {
                    holder.suggestionText.setText("");
                }
                break;
        }
        if (executedListener != null) {
            executedListener.onSuggestionExecuted(suggestion);
        }
    }

    private void showPopupWindow(View anchor, Suggestion suggestion) {
        List<String> options = new ArrayList<>();
        switch (suggestion.getType()) {
            case APP:
                options.add("App Info");
                break;
            case CONTACT:
                options.add("View Contact");
                break;
            case MESSAGE:
                options.add("Copy Text");
                break;
            case FILE:
                options.add("Share File");
                options.add("File Info");
                break;
            case PHONE_NUMBER:
                options.add("Open Whatsapp Chat");
                options.add("Copy Number");
                break;
            case MATH_RESULT:
                options.add("Copy Math Result");
                break;
            default:
                return;
        }

        ListPopupWindow popup = new ListPopupWindow(activity);
        popup.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1, options));
        popup.setAnchorView(anchor);
        popup.setModal(true);
        Drawable bg = AppCompatResources.getDrawable(activity, R.drawable.bg_popup_suggestion_long_click);
        popup.setBackgroundDrawable(bg);

        int horizontalMargin = activity.getResources().getDimensionPixelSize(R.dimen.popup_horizontal_margin);
        int popupWidth = Resources.getSystem().getDisplayMetrics().widthPixels - 2 * horizontalMargin;
        popup.setWidth(popupWidth);
        popup.setHorizontalOffset((anchor.getWidth() - popupWidth) / 2);

        popup.setOnItemClickListener((parent, view, position, id) -> {
            switch (options.get(position)) {
                case "App Info":
                    showAppInfo(suggestion.getText());
                    break;
                case "View Contact":
                    showContactDetails(suggestion);
                    break;
                case "Copy Text":
                    CoreUtils.copyToClipboard(activity, "Message", suggestion.getMessageBody(), false);
                    break;
                case "Share File":
                    shareFile(suggestion.getAddress());
                    break;
                case "File Info":
                    showFileInfo(suggestion);
                    break;
                case "Open Whatsapp Chat":
                    sendWhatsappMessage(suggestion.getAddress());
                    break;
                case "Copy Number":
                case "Copy Math Result":
                    CoreUtils.copyToClipboard(activity, "Thalamus", suggestion.getAddress(), false);
                    break;
            }
            popup.dismiss();
        });
        popup.show();
    }

    // -------------------------------------------------------------------------
    // Action Helpers
    // -------------------------------------------------------------------------

    private void openFile(@Nullable String filePath) {
        if (filePath == null) {
            return;
        }
        try {
            File file = new File(filePath);
            Uri fileUri = FileProvider.getUriForFile(activity, ThalamusContract.FILE_PROVIDER_AUTHORITY, file);
            String ext = MimeTypeMap.getFileExtensionFromUrl(fileUri.toString());
            String mimeType = ext != null
                    ? MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(Locale.ROOT))
                    : null;

            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(fileUri, mimeType != null ? mimeType : "*/*");
            intent.setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "No app available to open this file.", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareFile(String filePath) {
        File file = new File(filePath);
        Uri fileUri = FileProvider.getUriForFile(activity, ThalamusContract.FILE_PROVIDER_AUTHORITY, file);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("application/*");
        intent.putExtra(Intent.EXTRA_STREAM, fileUri);
        intent.setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(Intent.createChooser(intent, "Share file via"));
    }

    private void showFileInfo(Suggestion suggestion) {
        String filePath = suggestion.getAddress();
        if (filePath == null || filePath.trim().isEmpty()) {
            Toast.makeText(activity, "File path unavailable", Toast.LENGTH_SHORT).show();
            return;
        }
        File file = new File(filePath);
        String name = suggestion.getText();
        if (name == null || name.trim().isEmpty()) {
            name = file.getName();
        }
        String extension = MimeTypeMap.getFileExtensionFromUrl(Uri.fromFile(file).toString());
        String mimeType = (extension != null && !extension.isEmpty())
                ? MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.toLowerCase(Locale.ROOT))
                : null;

        StringBuilder info = new StringBuilder();
        info.append("Name: ").append(name).append("\n\n");
        info.append("Path: ").append(filePath);
        if (file.exists()) {
            info.append("\n\nSize: ").append(Formatter.formatFileSize(activity, file.length()));
            info.append("\nModified: ").append(DateFormat.getDateTimeInstance().format(new Date(file.lastModified())));
        }
        if (mimeType != null && !mimeType.isEmpty()) {
            info.append("\nType: ").append(mimeType);
        } else if (extension != null && !extension.isEmpty()) {
            info.append("\nType: ").append(extension.toUpperCase(Locale.ROOT));
        }

        new MaterialAlertDialogBuilder(activity)
                .setTitle("File Info")
                .setMessage(info.toString())
                .setPositiveButton("Open", (dialog, which) -> openFile(filePath))
                .setNeutralButton("Copy Path", (dialog, which) -> {
                    CoreUtils.copyToClipboard(activity, "Path", filePath, false);
                    Toast.makeText(activity, "Path copied", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showContactDetails(Suggestion suggestion) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(suggestion.getAddress())));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "No contacts app available.", Toast.LENGTH_SHORT).show();
        }
    }

    private void showMessage(Suggestion suggestion) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("smsto:" + suggestion.getAddress())));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "No messaging app available.", Toast.LENGTH_SHORT).show();
        }
    }

    private void showAppInfo(String appName) {
        try {
            PackageManager pm = activity.getPackageManager();
            for (ApplicationInfo appInfo : pm.getInstalledApplications(PackageManager.GET_META_DATA)) {
                CharSequence label = pm.getApplicationLabel(appInfo);
                if (label.toString().equalsIgnoreCase(appName)) {
                    Intent appInfoIntent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    appInfoIntent.setData(Uri.fromParts("package", appInfo.packageName, null));
                    activity.startActivity(appInfoIntent);
                    break;
                }
            }
        } catch (Exception e) {
            Log.d("SuggestionAdapter", "Failed to show app info");
        }
    }

    private void callNumber(String phoneNumber) {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.CALL_PHONE)
                == PackageManager.PERMISSION_GRANTED) {
            activity.startActivity(new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + phoneNumber)));
        } else {
            ActivityCompat.requestPermissions(
                    activity,
                    new String[]{Manifest.permission.CALL_PHONE},
                    DIRECT_CALL_PERMISSION_REQUEST_CODE);
        }
    }

    private void sendWhatsappMessage(String phoneNumber) {
        String normalized = AssistantActionHelper.normalizeWhatsAppNumber(phoneNumber);
        if (normalized.isEmpty()) {
            return;
        }
        String url = "https://api.whatsapp.com/send?phone=" + Uri.encode(normalized) + "&text=";
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        if (intent.resolveActivity(activity.getPackageManager()) != null) {
            activity.startActivity(intent);
        } else {
            Log.e("SuggestionAdapter", "No activity found to handle WhatsApp intent.");
        }
    }

    private void promptConfigureLocation() {
        new MaterialAlertDialogBuilder(activity)
                .setTitle("Location not configured")
                .setMessage("Sunrise and sunset require your latitude and longitude or GPS location permission. Open Location relevant features to configure them?")
                .setPositiveButton("Open Settings", (d, w) -> {
                    Intent intent = new Intent(activity, SettingsActivity.class);
                    intent.putExtra(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_LOCATION);
                    activity.startActivity(intent);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void hideKeyboard() {
        View focused = activity.getCurrentFocus();
        if (focused == null) {
            return;
        }
        InputMethodManager imm =
                (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(focused.getWindowToken(), 0);
        }
    }
}
