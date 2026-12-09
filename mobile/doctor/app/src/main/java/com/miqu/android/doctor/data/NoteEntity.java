package com.miqu.android.doctor.data;

public class NoteEntity {
    public long id;
    public String title;
    public String content;
    public String category;
    public long notebookId;
    public boolean isPinned;
    public boolean isBuiltIn;
    public long createdAt;
    public long updatedAt;

    public NoteEntity(
            long id,
            String title,
            String content,
            String category,
            long notebookId,
            boolean isPinned,
            boolean isBuiltIn,
            long createdAt,
            long updatedAt) {
        this.id = id;
        this.title = title;
        this.content = content;
        this.category = category;
        this.notebookId = notebookId;
        this.isPinned = isPinned;
        this.isBuiltIn = isBuiltIn;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }
}
