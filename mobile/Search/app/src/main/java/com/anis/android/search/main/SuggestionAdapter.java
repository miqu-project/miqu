package com.anis.android.search.main;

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
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.ListPopupWindow;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.RecyclerView;
import com.anis.android.search.R;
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
            holder.suggestionText.setJustificationMode(LineBreaker.JUSTIFICATION_MODE_INTER_WORD);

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
            TextInputEditText inputEditText = activity.findViewById(R.id.input_edit_text);
            if (inputEditText.hasFocus()){
                InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                imm.hideSoftInputFromWindow(inputEditText.getWindowToken(), 0);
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
                    String result = processPredefinedSuggestion(suggestion.getText());
                    holder.suggestionText.setText(result);
                    break;
            }

        });
    }


    private String processPredefinedSuggestion(String text) {
        String response = "";
        if (text.equals("sunset time") || text.equals("sunrise time")){
            LocalDate today = LocalDate.now();
            DateTimeFormatter formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.getDefault());
            String date = today.format(formatter);
            String[] dateParts = date.trim().split("/");
            int day = Integer.parseInt(dateParts[0]);
            int month = Integer.parseInt(dateParts[1]);
            int year = Integer.parseInt(dateParts[2]);
            String timeZoneId = TimeZone.getDefault().getID();
            double latitude = 26.33;
            double longitude = 90.88;
            Calendar sunrise = SunMotion.calculateSunrise(year, month, day, latitude, longitude, timeZoneId);
            Calendar sunset = SunMotion.calculateSunset(year, month, day, latitude, longitude, timeZoneId);
            SimpleDateFormat timeFormat = new SimpleDateFormat("hh:mm a", Locale.getDefault());
            if (text.equals("sunrise time")) {
                response = "Sunrises at " + timeFormat.format(sunrise.getTime());
            } else {
                response = "Sun sets at " + timeFormat.format(sunset.getTime());
            }

        }
        return response;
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

        File file = new File(filePath);
        Uri fileUri = FileProvider.getUriForFile(activity, "com.anis.android.search.fileprovider", file);

        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setData(fileUri);
        intent.setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(intent);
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
        Intent contactIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(suggestion.getAddress()));
        activity.startActivity(contactIntent);
    }

    private void showMessage(Suggestion suggestion) {
        Intent messageIntent = new Intent(Intent.ACTION_VIEW);
        messageIntent.setData(Uri.parse("smsto:" + suggestion.getAddress()));
        activity.startActivity(messageIntent);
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
        Uri fileUri = FileProvider.getUriForFile(activity, "com.anis.android.search.fileprovider", file);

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
