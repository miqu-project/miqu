package com.miqu.android.search.main;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.text.LineBreaker;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.StyleSpan;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.webkit.MimeTypeMap;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.ListPopupWindow;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.RecyclerView;
import com.miqu.android.search.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textview.MaterialTextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public class SuggestionAdapter extends RecyclerView.Adapter<SuggestionAdapter.SuggestionViewHolder> {


    private final Activity activity;
    private final List<Suggestion> suggestions;
    private final int DIRECT_CALL_PERMISSION_REQUEST_CODE =666;

    public SuggestionAdapter(Activity activity, List<Suggestion> suggestions) {
        this.activity = activity;
        this.suggestions = suggestions;
    }

    @NonNull
    @Override
    public SuggestionViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(activity).inflate(R.layout.item_suggestion, parent, false);
        return new SuggestionViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull SuggestionViewHolder holder, int position) {
        Suggestion suggestion = suggestions.get(position);
        holder.suggestionIcon.setImageDrawable(suggestion.getIconDrawable());

        // Display message details if the suggestion is of type MESSAGE
        if (suggestion.getType() == SuggestionType.MESSAGE) {
            String address = suggestion.getAddress();
            String messageBody = suggestion.getMessageBody();

            // Create a SpannableString to apply styles to the address and message
            SpannableString displayText = new SpannableString(address + "\n" + messageBody);
            displayText.setSpan(new StyleSpan(Typeface.BOLD), 0, address.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            displayText.setSpan(new StyleSpan(Typeface.NORMAL), address.length() + 1, displayText.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

            holder.suggestionText.setText(displayText);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                holder.suggestionText.setJustificationMode(LineBreaker.JUSTIFICATION_MODE_INTER_WORD);
            }

        } else  if (suggestion.getType() == SuggestionType.FILE) {
            String name = suggestion.getText();
            String path = suggestion.getAddress();
            SpannableString displayText = new SpannableString(name + "\n" + path);
            displayText.setSpan(new StyleSpan(Typeface.NORMAL), 0, name.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            displayText.setSpan(new StyleSpan(Typeface.NORMAL), name.length() + 1, displayText.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            displayText.setSpan(new AbsoluteSizeSpan(10, true), name.length() + 1, displayText.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            holder.suggestionText.setText(displayText);

        }  else {
            holder.suggestionText.setText(suggestion.getText());
        }

        // Long click to show popup menu
        holder.itemView.setOnLongClickListener(v -> {
            View focused = activity.getCurrentFocus();
            if (focused != null) {
                InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(focused.getWindowToken(), 0);
                }
            }

            showPopupWindow(holder.itemView, suggestion);
            return true;
        });

        // On click handling for different suggestion types
        holder.itemView.setOnClickListener(v -> {
            switch (suggestion.getType()) {
                case APP:
                    launchApp(suggestion.getText());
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
                case CUSTOM_PREDEFINED_SUGGESTION:
                    String text = suggestion.getText();
                    if (text.equals("sunset time") || text.equals("sunrise time")) {
                        String result = LocationFeatureHelper.formatSunQueryResponse(
                                activity, text.equals("sunrise time"), text.equals("sunset time"));
                        if (result == null) {
                            promptConfigureLocation();
                        } else {
                            holder.suggestionText.setText(result);
                        }
                    } else {
                        String result = processPredefinedSuggestion(text);
                        holder.suggestionText.setText(result);
                    }
                    break;
            }

        });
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

    private String processPredefinedSuggestion(String text) {
        return "";
    }


    @Override
    public int getItemCount() {
        return suggestions.size();
    }

    static class SuggestionViewHolder extends RecyclerView.ViewHolder {
        final MaterialTextView suggestionText;
        final ShapeableImageView suggestionIcon;

        public SuggestionViewHolder(@NonNull View itemView) {
            super(itemView);
            suggestionText = itemView.findViewById(R.id.suggestion_text);
            suggestionIcon = itemView.findViewById(R.id.suggestion_icon);
        }
    }

    // Method to open a file
    private void openFile(String filePath) {
        if (filePath == null) {
            return;
        }
        try {
            File file = new File(filePath);
            Uri fileUri = FileProvider.getUriForFile(activity, "com.miqu.android.search.fileprovider", file);
            String ext = MimeTypeMap.getFileExtensionFromUrl(fileUri.toString());
            String mimeType = ext != null ? MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(Locale.ROOT)) : null;

            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(fileUri, mimeType != null ? mimeType : "*/*");
            intent.setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "No app available to open this file.", Toast.LENGTH_SHORT).show();
        }
    }

    // Method to launch an app by its name
    private void launchApp(String appName) {
        try {
            PackageManager packageManager = activity.getPackageManager();
            List<ApplicationInfo> appsList = packageManager.getInstalledApplications(PackageManager.GET_META_DATA);

            for (ApplicationInfo appInfo : appsList) {
                CharSequence appLabel = packageManager.getApplicationLabel(appInfo);
                if (appLabel.toString().equalsIgnoreCase(appName)) {
                    String packageName = appInfo.packageName;
                    Intent launchIntent = packageManager.getLaunchIntentForPackage(packageName);
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        activity.startActivity(launchIntent);
                    }
                    break;
                }
            }
        } catch (Exception e) {
            Log.d("LaunchApp", "Failed to launch app");
        }
    }

    private void showContactDetails(Suggestion suggestion) {
        try {
            Intent contactIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(suggestion.getAddress()));
            activity.startActivity(contactIntent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "No contacts app available.", Toast.LENGTH_SHORT).show();
        }
    }

    private void showMessage(Suggestion suggestion) {
        try {
            Intent messageIntent = new Intent(Intent.ACTION_VIEW);
            messageIntent.setData(Uri.parse("smsto:" + suggestion.getAddress()));
            activity.startActivity(messageIntent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "No messaging app available.", Toast.LENGTH_SHORT).show();
        }
    }

    private void showAppInfo(String appName) {
        try {
            PackageManager packageManager = activity.getPackageManager();
            List<ApplicationInfo> appsList = packageManager.getInstalledApplications(PackageManager.GET_META_DATA);

            for (ApplicationInfo appInfo : appsList) {
                CharSequence appLabel = packageManager.getApplicationLabel(appInfo);
                if (appLabel.toString().equalsIgnoreCase(appName)) {
                    String packageName = appInfo.packageName;
                    Intent appInfoIntent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    Uri uri = Uri.fromParts("package", packageName, null);
                    appInfoIntent.setData(uri);
                    activity.startActivity(appInfoIntent);
                    break;
                }
            }
        } catch (Exception e) {
            Log.d("LaunchApp", "Failed to show app info");
        }
    }

    // Method to share a file
    private void shareFile(String filePath) {
        File file = new File(filePath);
        Uri fileUri = FileProvider.getUriForFile(activity, "com.miqu.android.search.fileprovider", file);

        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("application/*"); // Adjust MIME type based on the file type
        intent.putExtra(Intent.EXTRA_STREAM, fileUri);
        intent.setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(Intent.createChooser(intent, "Share file via"));
    }

    private void callNumber(String phoneNumber){
        if (ContextCompat.checkSelfPermission(activity, android.Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            Intent callIntent = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + phoneNumber));
            activity.startActivity(callIntent);
        } else {
            ActivityCompat.requestPermissions(activity, new String[]{Manifest.permission.CALL_PHONE}, DIRECT_CALL_PERMISSION_REQUEST_CODE);
        }

    }

    private void showPopupWindow(View anchor, Suggestion suggestion) {

        // Prepare the options to show in the popup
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
                break;
            case PHONE_NUMBER:
                options.add("Open Whatsapp Chat");
                options.add("Copy Number");
                break;
            case MATH_RESULT:
                options.add("Copy Math Result");
                break;
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1, options);

        // Create the ListPopupWindow
        ListPopupWindow listPopupWindow = new ListPopupWindow(activity);
        listPopupWindow.setAdapter(adapter);
        listPopupWindow.setAnchorView(anchor);
        listPopupWindow.setModal(true);
        Drawable bg = AppCompatResources.getDrawable(activity,R.drawable.bg_popup_suggestion_long_click);
        listPopupWindow.setBackgroundDrawable(bg);
        listPopupWindow.setWidth(ViewGroup.LayoutParams.WRAP_CONTENT);
        int horizontalMargin = activity.getResources().getDimensionPixelSize(R.dimen.popup_horizontal_margin); // Define a margin in dimens.xml
        int screenWidth = Resources.getSystem().getDisplayMetrics().widthPixels;
        int popupWidth = screenWidth - 2 * horizontalMargin;  // Adjust width based on screen width and margin
        listPopupWindow.setWidth(popupWidth);
        int anchorWidth = anchor.getWidth();
        int horizontalOffset = (anchorWidth - popupWidth) / 2;
        listPopupWindow.setHorizontalOffset(horizontalOffset);

        listPopupWindow.setOnItemClickListener((parent, view, position, id) -> {
            String option = options.get(position);
            switch (option) {
                case "App Info":
                    showAppInfo(suggestion.getText());
                    break;
                case "View Contact":
                    showContactDetails(suggestion);
                    break;
                case "Copy Text":
                    copyToClipboard(suggestion.getMessageBody());
                    break;
                case "Share File":
                    shareFile(suggestion.getAddress());
                    break;
                case "Open Whatsapp Chat":
                    sendWhatsappMessage(suggestion.getAddress());
                    break;
                case "Copy Number":
                    copyToClipboard(suggestion.getAddress());
                    break;
                case "Copy Math Result":
                    copyToClipboard(suggestion.getAddress());
                    break;
            }
            listPopupWindow.dismiss();
        });
        listPopupWindow.show();
    }



    private void sendWhatsappMessage(String phoneNumber) {
        String url ="";
        if (phoneNumber.contains("+")) {
            url = "https://api.whatsapp.com/send?phone=" + phoneNumber + "&text=";
        } else{
            url = "https://api.whatsapp.com/send?phone=+91" + phoneNumber + "&text=";
        }

        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        if (intent.resolveActivity(activity.getPackageManager()) != null) {
            activity.startActivity(intent);
        } else {
            Log.e("OpenLink", "No activity found to handle the intent.");
        }
    }


    private void copyToClipboard(String message) {
        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            ClipData clip = ClipData.newPlainText("Message", message);
            clipboard.setPrimaryClip(clip);
        }
    }


}
