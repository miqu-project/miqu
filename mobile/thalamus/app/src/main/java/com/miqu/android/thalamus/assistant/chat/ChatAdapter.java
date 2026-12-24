package com.miqu.android.thalamus.assistant.chat;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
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
            // Partial update during streaming: update message text only.
            Message message = messageList.get(position);
            if (holder instanceof SentMessageHolder) {
                ((SentMessageHolder) holder).messageText.setText(message.getMessage());
            } else if (holder instanceof ReceivedMessageHolder) {
                ((ReceivedMessageHolder) holder).messageText.setText(message.getMessage());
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
        final TextView messageText;
        final View btnCopy;
        final View btnSendBack;
        final MaterialButton btnAction;
        final View btnMore;

        ReceivedMessageHolder(View itemView) {
            super(itemView);
            messageText = itemView.findViewById(R.id.text_message);
            btnCopy = itemView.findViewById(R.id.btn_copy_response);
            btnSendBack = itemView.findViewById(R.id.btn_send_response_back);
            btnAction = itemView.findViewById(R.id.btn_action_response);
            btnMore = itemView.findViewById(R.id.btn_more_response);
        }

        void bind(Message message, boolean isProcessTextCall, @Nullable MessageActionListener listener) {
            String text = message.getMessage() != null ? message.getMessage() : "";
            messageText.setText(text);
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
