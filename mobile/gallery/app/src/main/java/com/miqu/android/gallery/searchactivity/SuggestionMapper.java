package com.miqu.android.gallery.searchactivity;

import com.miqu.android.gallery.main.foldersfragment.Album;

import java.util.ArrayList;
import java.util.List;

public class SuggestionMapper {

    public static List<SuggestionAlbumItem> fromAlbums(List<Album> albums) {

        List<SuggestionAlbumItem> result = new ArrayList<>();

        for (Album album : albums) {

            result.add(new SuggestionAlbumItem(
                    album.getId(),
                    album.getName(),
                    album.getItemCount(),
                    album.getCoverUri()
            ));
        }

        return result;
    }
}