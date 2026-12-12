package com.miqu.android.services.autofill;

import android.app.assist.AssistStructure;
import android.os.Build;
import android.os.CancellationSignal;
import android.service.autofill.AutofillService;
import android.service.autofill.Dataset;
import android.service.autofill.Field;
import android.service.autofill.FillCallback;
import android.service.autofill.FillContext;
import android.service.autofill.FillRequest;
import android.service.autofill.FillResponse;
import android.service.autofill.Presentations;
import android.service.autofill.SaveCallback;
import android.service.autofill.SaveInfo;
import android.service.autofill.SaveRequest;
import android.text.InputType;
import android.util.Log;
import android.util.Pair;
import android.view.View;
import android.view.ViewStructure;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;
import android.widget.RemoteViews;

import androidx.annotation.NonNull;

import com.miqu.android.services.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MyAutofillService extends AutofillService {
    private static final String TAG = "MiquAutofillService";
    private DatabaseHelper databaseHelper;

    private static class ParsedFields {
        AutofillId usernameId;
        AutofillId passwordId;
        String usernameValue;
        String passwordValue;
        String webDomain;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        databaseHelper = new DatabaseHelper(this);
    }

    @Override
    public void onFillRequest(
            @NonNull FillRequest request,
            @NonNull CancellationSignal cancellationSignal,
            @NonNull FillCallback callback) {
        if (cancellationSignal.isCanceled()) {
            return;
        }

        List<FillContext> fillContexts = request.getFillContexts();
        if (fillContexts.isEmpty()) {
            callback.onSuccess(null);
            return;
        }

        AssistStructure structure = fillContexts.get(fillContexts.size() - 1).getStructure();
        String packageName = structure.getActivityComponent() != null
                ? structure.getActivityComponent().getPackageName()
                : "";

        ParsedFields fields = new ParsedFields();
        for (int i = 0; i < structure.getWindowNodeCount(); i++) {
            AssistStructure.WindowNode windowNode = structure.getWindowNodeAt(i);
            if (windowNode != null && windowNode.getRootViewNode() != null) {
                traverseViewNode(windowNode.getRootViewNode(), fields);
            }
        }

        if (fields.passwordId == null && fields.usernameId == null) {
            callback.onSuccess(null);
            return;
        }

        String targetKey = (fields.webDomain != null && !fields.webDomain.isEmpty())
                ? fields.webDomain
                : packageName;

        List<DatabaseHelper.Credential> credentials = databaseHelper.getCredentials(targetKey);
        if (credentials.isEmpty() && fields.webDomain != null && !packageName.isEmpty()) {
            credentials = databaseHelper.getCredentials(packageName);
        }

        Log.d(TAG, "onFillRequest pkg=" + packageName
                + " webDomain=" + fields.webDomain
                + " userField=" + (fields.usernameId != null)
                + " passField=" + (fields.passwordId != null)
                + " matches=" + credentials.size());

        FillResponse.Builder responseBuilder = new FillResponse.Builder();
        boolean hasDatasets = false;

        if (!credentials.isEmpty() && (fields.passwordId != null || fields.usernameId != null)) {
            for (DatabaseHelper.Credential credential : credentials) {
                Dataset dataset = buildDataset(credential, fields);
                if (dataset != null) {
                    responseBuilder.addDataset(dataset);
                    hasDatasets = true;
                }
            }
        }

        SaveInfo saveInfo = buildSaveInfo(fields);
        if (saveInfo != null) {
            responseBuilder.setSaveInfo(saveInfo);
        }

        if (!hasDatasets && saveInfo == null) {
            callback.onSuccess(null);
            return;
        }

        callback.onSuccess(responseBuilder.build());
    }

    @Override
    public void onSaveRequest(@NonNull SaveRequest request, @NonNull SaveCallback callback) {
        List<FillContext> fillContexts = request.getFillContexts();
        if (fillContexts.isEmpty()) {
            callback.onFailure("No fill context available");
            return;
        }

        AssistStructure structure = fillContexts.get(fillContexts.size() - 1).getStructure();
        String packageName = structure.getActivityComponent() != null
                ? structure.getActivityComponent().getPackageName()
                : "";

        ParsedFields fields = new ParsedFields();
        for (int i = 0; i < structure.getWindowNodeCount(); i++) {
            AssistStructure.WindowNode windowNode = structure.getWindowNodeAt(i);
            if (windowNode != null && windowNode.getRootViewNode() != null) {
                traverseViewNode(windowNode.getRootViewNode(), fields);
            }
        }

        if (fields.passwordValue == null || fields.passwordValue.isEmpty()) {
            callback.onFailure("No password value found to save");
            return;
        }

        String target = (fields.webDomain != null && !fields.webDomain.isEmpty())
                ? fields.webDomain
                : packageName;
        String label = (fields.webDomain != null && !fields.webDomain.isEmpty())
                ? fields.webDomain
                : packageName;

        databaseHelper.addNewPassword(label, target, fields.usernameValue, fields.passwordValue);
        Log.d(TAG, "Saved credentials for target: " + target);
        callback.onSuccess();
    }

    private SaveInfo buildSaveInfo(ParsedFields fields) {
        if (fields.passwordId == null) {
            return null;
        }
        SaveInfo.Builder saveBuilder = new SaveInfo.Builder(
                SaveInfo.SAVE_DATA_TYPE_PASSWORD,
                new AutofillId[]{fields.passwordId}
        );
        if (fields.usernameId != null) {
            saveBuilder.setOptionalIds(new AutofillId[]{fields.usernameId});
        }
        return saveBuilder.build();
    }

    private Dataset buildDataset(DatabaseHelper.Credential credential, ParsedFields fields) {
        String displayUser = (credential.username != null && !credential.username.isEmpty())
                ? credential.username
                : credential.name;
        RemoteViews presentation = new RemoteViews(getPackageName(), R.layout.autofill_item);
        presentation.setTextViewText(R.id.autofill_title, displayUser);
        presentation.setTextViewText(R.id.autofill_subtitle, credential.target + " • ••••••••");

        Dataset.Builder datasetBuilder = new Dataset.Builder();
        boolean anyFieldSet = false;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Presentations presentations = new Presentations.Builder()
                    .setMenuPresentation(presentation)
                    .build();

            if (fields.passwordId != null && credential.password != null && !credential.password.isEmpty()) {
                Field.Builder passwordField = new Field.Builder()
                        .setValue(AutofillValue.forText(credential.password))
                        .setPresentations(presentations);
                datasetBuilder.setField(fields.passwordId, passwordField.build());
                anyFieldSet = true;
            }

            if (fields.usernameId != null && credential.username != null && !credential.username.isEmpty()) {
                Field.Builder usernameField = new Field.Builder()
                        .setValue(AutofillValue.forText(credential.username))
                        .setPresentations(presentations);
                datasetBuilder.setField(fields.usernameId, usernameField.build());
                anyFieldSet = true;
            }
        } else {
            if (fields.passwordId != null && credential.password != null && !credential.password.isEmpty()) {
                datasetBuilder.setValue(
                        fields.passwordId,
                        AutofillValue.forText(credential.password),
                        presentation
                );
                anyFieldSet = true;
            }
            if (fields.usernameId != null && credential.username != null && !credential.username.isEmpty()) {
                datasetBuilder.setValue(
                        fields.usernameId,
                        AutofillValue.forText(credential.username),
                        presentation
                );
                anyFieldSet = true;
            }
        }

        return anyFieldSet ? datasetBuilder.build() : null;
    }

    private void traverseViewNode(AssistStructure.ViewNode node, ParsedFields fields) {
        if (fields.webDomain == null && node.getWebDomain() != null && !node.getWebDomain().isEmpty()) {
            fields.webDomain = node.getWebDomain();
        }

        AutofillId autofillId = node.getAutofillId();
        if (autofillId != null) {
            boolean isPassword = false;
            boolean isUsername = false;

            String[] autofillHints = node.getAutofillHints();
            if (autofillHints != null) {
                for (String rawHint : autofillHints) {
                    if (rawHint == null) continue;
                    String h = rawHint.toLowerCase(Locale.ROOT);
                    if (h.contains("password")) {
                        isPassword = true;
                    } else if (h.equals("username") || h.equals("emailaddress") || h.equals("phone") || h.contains("email")) {
                        isUsername = true;
                    }
                }
            }

            ViewStructure.HtmlInfo htmlInfo = node.getHtmlInfo();
            if (htmlInfo != null && htmlInfo.getAttributes() != null) {
                for (Pair<String, String> attr : htmlInfo.getAttributes()) {
                    if (attr.first == null || attr.second == null) continue;
                    String key = attr.first.toLowerCase(Locale.ROOT);
                    String val = attr.second.toLowerCase(Locale.ROOT);
                    if ("type".equals(key) && "password".equals(val)) {
                        isPassword = true;
                    } else if ("autocomplete".equals(key)) {
                        if (val.contains("password")) {
                            isPassword = true;
                        } else if (val.equals("username") || val.equals("email")) {
                            isUsername = true;
                        }
                    } else if (("type".equals(key) && "email".equals(val))
                            || ("name".equals(key) && (val.contains("user") || val.contains("email") || val.contains("login")))) {
                        isUsername = true;
                    }
                }
            }

            if (!isPassword && !isUsername) {
                int inputType = node.getInputType();
                int variation = inputType & InputType.TYPE_MASK_VARIATION;
                int inputClass = inputType & InputType.TYPE_MASK_CLASS;
                if (inputClass == InputType.TYPE_CLASS_TEXT) {
                    if (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                            || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                            || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) {
                        isPassword = true;
                    } else if (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                            || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS) {
                        isUsername = true;
                    }
                }
            }

            if (!isPassword && !isUsername && node.getHint() != null) {
                String hint = node.getHint().trim().toLowerCase(Locale.ROOT);
                if (!hint.isEmpty()) {
                    if (hint.contains("password")) {
                        isPassword = true;
                    } else if (hint.contains("email") || hint.contains("username")
                            || hint.contains("user name") || hint.contains("phone")
                            || hint.contains("mobile")) {
                        isUsername = true;
                    }
                }
            }

            String textVal = null;
            AutofillValue value = node.getAutofillValue();
            if (value != null && value.isText()) {
                textVal = value.getTextValue().toString();
            }

            if (isPassword && fields.passwordId == null) {
                fields.passwordId = autofillId;
                fields.passwordValue = textVal;
            } else if (isUsername && fields.usernameId == null) {
                fields.usernameId = autofillId;
                fields.usernameValue = textVal;
            }
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            AssistStructure.ViewNode child = node.getChildAt(i);
            if (child != null) {
                traverseViewNode(child, fields);
            }
        }
    }
}
