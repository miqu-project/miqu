package com.miqu.android.thalamus.assistant.chat;

import android.content.Context;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.AttrRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.ImageViewCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.miqu.android.thalamus.R;

import java.util.List;

/**
 * Displays sent and received chat bubbles in Voice Plate with copy/edit/share actions.
 */
public class ChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final int VIEW_TYPE_SENT = 1;
    private static final int VIEW_TYPE_RECEIVED = 2;

    private static final int MENU_COPY = 1;
    private static final int MENU_EDIT = 2;
    private static final int MENU_SHARE = 3;
    private static final int MENU_SEND_BACK = 4;

    public interface MessageActionListener {
        void onCopyMessage(String text);
        void onEditSentMessage(Message message);
        void onShareMessage(String text);
        void onSendResponseBack(String text);
        void onOpenAiSettings();
    }

    private final List<Message> messageList;
    @Nullable private MessageActionListener actionListener;
    private boolean isProcessTextCall;

    public ChatAdapter(List<Message> messageList) {
        this.messageList = messageList;
    }

    public void setMessageActionListener(@Nullable MessageActionListener listener) {
        this.actionListener = listener;
    }

    public void setProcessTextCall(boolean processTextCall) {
        if (this.isProcessTextCall != processTextCall) {
            this.isProcessTextCall = processTextCall;
            notifyDataSetChanged();
        }
    }

    @Override
    public int getItemViewType(int position) {
        return messageList.get(position).isSent() ? VIEW_TYPE_SENT : VIEW_TYPE_RECEIVED;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == VIEW_TYPE_SENT) {
            return new SentMessageHolder(inflater.inflate(R.layout.item_message_sent, parent, false));
        }
        return new ReceivedMessageHolder(inflater.inflate(R.layout.item_message_received, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Message message = messageList.get(position);
        if (holder.getItemViewType() == VIEW_TYPE_SENT) {
            ((SentMessageHolder) holder).bind(message, actionListener);
        } else {
            ((ReceivedMessageHolder) holder).bind(message, isProcessTextCall, actionListener);
        }
    }

    @Override
    public void onBindViewHolder(
            @NonNull RecyclerView.ViewHolder holder,
            int position,
            @NonNull List<Object> payloads) {
        if (!payloads.isEmpty()) {
            // Partial update during streaming: update text and model header without flicker.
            Message message = messageList.get(position);
            if (holder instanceof SentMessageHolder) {
                ((SentMessageHolder) holder).messageText.setText(message.getMessage());
            } else if (holder instanceof ReceivedMessageHolder) {
                ((ReceivedMessageHolder) holder).bindStreamingContent(message);
            }
        } else {
            super.onBindViewHolder(holder, position, payloads);
        }
    }

    @Override
    public int getItemCount() {
        return messageList.size();
    }

    private static void showResponseMenu(
            Context context,
            View anchor,
            String text,
            boolean isProcessTextCall,
            @Nullable MessageActionListener listener) {
        if (listener == null) {
            return;
        }
        PopupMenu popup = new PopupMenu(context, anchor);
        popup.getMenu().add(Menu.NONE, MENU_COPY, 0, "Copy");
        popup.getMenu().add(Menu.NONE, MENU_SHARE, 1, "Share");
        if (isProcessTextCall) {
            popup.getMenu().add(Menu.NONE, MENU_SEND_BACK, 2, "Send response back");
        }
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == MENU_COPY) {
                listener.onCopyMessage(text);
                return true;
            } else if (id == MENU_SHARE) {
                listener.onShareMessage(text);
                return true;
            } else if (id == MENU_SEND_BACK) {
                listener.onSendResponseBack(text);
                return true;
            }
            return false;
        });
        popup.show();
    }

    static class SentMessageHolder extends RecyclerView.ViewHolder {
        final TextView messageText;
        final ImageView attachmentImage;
        final TextView attachmentFile;
        final View bubbleContainer;

        SentMessageHolder(View itemView) {
            super(itemView);
            bubbleContainer = itemView.findViewById(R.id.sent_bubble_container);
            messageText = itemView.findViewById(R.id.text_message);
            attachmentImage = itemView.findViewById(R.id.sent_attachment_image);
            attachmentFile = itemView.findViewById(R.id.sent_attachment_file);
        }

        void bind(Message message, @Nullable MessageActionListener listener) {
            String text = message.getMessage();
            if (text == null || text.trim().isEmpty()) {
                messageText.setVisibility(View.GONE);
                messageText.setText("");
            } else {
                messageText.setVisibility(View.VISIBLE);
                messageText.setText(text);
            }

            if (message.getAttachmentUri() != null) {
                if (message.isImageAttachment()) {
                    attachmentImage.setVisibility(View.VISIBLE);
                    attachmentFile.setVisibility(View.GONE);
                    attachmentImage.setImageURI(null);
                    attachmentImage.setImageURI(message.getAttachmentUri());
                } else {
                    attachmentImage.setVisibility(View.GONE);
                    attachmentFile.setVisibility(View.VISIBLE);
                    String name = message.getAttachmentName();
                    attachmentFile.setText(name != null && !name.isEmpty() ? name : "Attached file");
                }
            } else {
                attachmentImage.setVisibility(View.GONE);
                attachmentFile.setVisibility(View.GONE);
            }

            View.OnLongClickListener longClickListener = v -> {
                if (listener == null) {
                    return false;
                }
                boolean hasText = text != null && !text.trim().isEmpty();
                if (!hasText && message.getAttachmentUri() == null) {
                    return false;
                }
                PopupMenu popup = new PopupMenu(
                        v.getContext(), bubbleContainer != null ? bubbleContainer : messageText);
                if (hasText) {
                    popup.getMenu().add(Menu.NONE, MENU_COPY, 0, "Copy");
                }
                popup.getMenu().add(Menu.NONE, MENU_EDIT, 1, "Edit");
                popup.setOnMenuItemClickListener(item -> {
                    if (item.getItemId() == MENU_COPY && hasText) {
                        listener.onCopyMessage(text);
                        return true;
                    } else if (item.getItemId() == MENU_EDIT) {
                        listener.onEditSentMessage(message);
                        return true;
                    }
                    return false;
                });
                popup.show();
                return true;
            };
            messageText.setOnLongClickListener(longClickListener);
            if (bubbleContainer != null) {
                bubbleContainer.setOnLongClickListener(longClickListener);
            }
            itemView.setOnLongClickListener(longClickListener);
        }
    }

    static class ReceivedMessageHolder extends RecyclerView.ViewHolder {
        final View modelHeaderRow;
        final ImageView modelHeaderIcon;
        final TextView modelSourceText;
        final MaterialCardView modelBadgeCard;
        final TextView modelBadgeText;
        final TextView messageText;
        final View btnCopy;
        final View btnSendBack;
        final MaterialButton btnAction;
        final View btnMore;

        ReceivedMessageHolder(View itemView) {
            super(itemView);
            modelHeaderRow = itemView.findViewById(R.id.model_header_row);
            modelHeaderIcon = itemView.findViewById(R.id.model_header_icon);
            modelSourceText = itemView.findViewById(R.id.model_source_text);
            modelBadgeCard = itemView.findViewById(R.id.model_badge_card);
            modelBadgeText = itemView.findViewById(R.id.model_badge_text);
            messageText = itemView.findViewById(R.id.text_message);
            btnCopy = itemView.findViewById(R.id.btn_copy_response);
            btnSendBack = itemView.findViewById(R.id.btn_send_response_back);
            btnAction = itemView.findViewById(R.id.btn_action_response);
            btnMore = itemView.findViewById(R.id.btn_more_response);
        }

        private static int resolveAttrColor(@NonNull Context context, @AttrRes int attr) {
            TypedValue tv = new TypedValue();
            context.getTheme().resolveAttribute(attr, tv, true);
            return tv.data;
        }

        void bindModelHeader(@NonNull Message message) {
            if (modelHeaderRow == null) return;
            String source = message.getSourceLabel();
            String model = message.getModelLabel();
            if (source == null || source.trim().isEmpty()) {
                modelHeaderRow.setVisibility(View.GONE);
                return;
            }
            Context ctx = itemView.getContext();
            boolean isLocal = message.isLocalModel();
            modelHeaderRow.setVisibility(View.VISIBLE);
            if (modelSourceText != null) {
                modelSourceText.setText(source.trim());
            }
            if (modelHeaderIcon != null) {
                int iconColor = resolveAttrColor(
                        ctx, isLocal ? androidx.appcompat.R.attr.colorPrimary
                                : com.google.android.material.R.attr.colorOnSurfaceVariant);
                ImageViewCompat.setImageTintList(modelHeaderIcon, ColorStateList.valueOf(iconColor));
            }
            if (modelBadgeCard != null && modelBadgeText != null) {
                if (model != null && !model.trim().isEmpty()) {
                    modelBadgeCard.setVisibility(View.VISIBLE);
                    modelBadgeText.setText(model.trim());
                    if (isLocal) {
                        int bg = resolveAttrColor(ctx, com.google.android.material.R.attr.colorSecondaryContainer);
                        int fg = resolveAttrColor(ctx, com.google.android.material.R.attr.colorOnSecondaryContainer);
                        modelBadgeCard.setCardBackgroundColor(bg);
                        modelBadgeCard.setStrokeWidth(0);
                        modelBadgeText.setTextColor(fg);
                    } else {
                        int bg = resolveAttrColor(ctx, com.google.android.material.R.attr.colorSurfaceContainerHighest);
                        int fg = resolveAttrColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant);
                        int stroke = resolveAttrColor(ctx, com.google.android.material.R.attr.colorOutlineVariant);
                        modelBadgeCard.setCardBackgroundColor(bg);
                        modelBadgeCard.setStrokeColor(stroke);
                        modelBadgeCard.setStrokeWidth(
                                Math.round(ctx.getResources().getDisplayMetrics().density));
                        modelBadgeText.setTextColor(fg);
                    }
                } else {
                    modelBadgeCard.setVisibility(View.GONE);
                }
            }
        }

        void bindStreamingContent(@NonNull Message message) {
            bindModelHeader(message);
            String text = message.getMessage() != null ? message.getMessage() : "";
            Context ctx = itemView.getContext();
            if (text.isEmpty() && message.isStreaming()) {
                messageText.setText("Thinking…");
                messageText.setTextColor(resolveAttrColor(
                        ctx, com.google.android.material.R.attr.colorOnSurfaceVariant));
            } else {
                messageText.setText(text);
                messageText.setTextColor(resolveAttrColor(
                        ctx, com.google.android.material.R.attr.colorOnSurface));
            }
        }

        void bind(Message message, boolean isProcessTextCall, @Nullable MessageActionListener listener) {
            bindStreamingContent(message);
            messageText.setMovementMethod(null);
            if (btnCopy != null) {
                btnCopy.setOnClickListener(v -> {
                    if (listener != null) {
                        listener.onCopyMessage(message.getMessage());
                    }
                });
            }
            if (btnSendBack != null) {
                btnSendBack.setVisibility(isProcessTextCall ? View.VISIBLE : View.GONE);
                btnSendBack.setOnClickListener(v -> {
                    if (listener != null) {
                        listener.onSendResponseBack(message.getMessage());
                    }
                });
            }
            if (btnAction != null) {
                if (message.hasOpenAiSettingsAction()) {
                    btnAction.setVisibility(View.VISIBLE);
                    btnAction.setEnabled(true);
                    btnAction.setText("AI Settings");
                    btnAction.setOnClickListener(v -> {
                        if (listener != null) {
                            listener.onOpenAiSettings();
                        }
                    });
                } else {
                    btnAction.setVisibility(View.GONE);
                    btnAction.setOnClickListener(null);
                }
            }
            if (btnMore != null) {
                btnMore.setOnClickListener(v -> showResponseMenu(
                        v.getContext(), v, message.getMessage(), isProcessTextCall, listener));
            }
        }
    }
}
