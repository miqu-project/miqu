package com.miqu.android.doctor.data;

public class NotebookEntity {
    public long id;
    public String name;
    public String icon;
    public boolean isBuiltIn;
    public int noteCount;
    public long createdAt;
    public long updatedAt;

    public NotebookEntity(
            long id,
            String name,
            String icon,
            boolean isBuiltIn,
            int noteCount,
            long createdAt,
            long updatedAt) {
        this.id = id;
        this.name = name;
        this.icon = icon;
        this.isBuiltIn = isBuiltIn;
        this.noteCount = noteCount;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }
}
