package com.miqu.android.gallery.editors.image;

import android.graphics.ColorMatrix;

import java.util.*;

public class FiltersRepo {

    // Filter definitions
    public static class FilterDefinition {
        public final String name;
        public final ColorMatrix colorMatrix;

        public FilterDefinition(String name, ColorMatrix colorMatrix) {
            this.name = name;
            this.colorMatrix = colorMatrix;
        }
    }

    // List of all available filters
    private static final List<FilterDefinition> filters = new ArrayList<>();

    static {
        // Basic filters
        filters.add(new FilterDefinition("Normal", createNormalFilter()));
        filters.add(new FilterDefinition("Grayscale", createGrayscaleFilter()));
        filters.add(new FilterDefinition("Sepia", createSepiaFilter()));

        // Color filters
        filters.add(new FilterDefinition("Warm", createWarmFilter()));
        filters.add(new FilterDefinition("Cool", createCoolFilter()));
        filters.add(new FilterDefinition("Vintage", createVintageFilter()));

        // Brightness/Contrast
        filters.add(new FilterDefinition("Brighten", createBrightenFilter()));
        filters.add(new FilterDefinition("Darken", createDarkenFilter()));
        filters.add(new FilterDefinition("High Contrast", createHighContrastFilter()));

        // Artistic filters
        filters.add(new FilterDefinition("Invert", createInvertFilter()));
        filters.add(new FilterDefinition("Posterize", createPosterizeFilter()));

        // Color tint filters
        filters.add(new FilterDefinition("Red Tint", createRedTintFilter()));
        filters.add(new FilterDefinition("Green Tint", createGreenTintFilter()));
        filters.add(new FilterDefinition("Blue Tint", createBlueTintFilter()));

        // Special effects
        filters.add(new FilterDefinition("Boost", createBoostFilter()));
        filters.add(new FilterDefinition("Fade", createFadeFilter()));
    }

    // ==================== FILTER CREATION METHODS ====================

    private static ColorMatrix createNormalFilter() {
        return new ColorMatrix(); // Identity matrix
    }

    private static ColorMatrix createGrayscaleFilter() {
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(0);
        return cm;
    }

    private static ColorMatrix createSepiaFilter() {
        ColorMatrix cm = new ColorMatrix();
        cm.setScale(1f, 0.95f, 0.82f, 1f);
        return cm;
    }

    private static ColorMatrix createWarmFilter() {
        float[] matrix = {
                1.1f, 0.1f, 0.0f, 0, 10,
                0.0f, 1.0f, 0.0f, 0, 0,
                0.0f, 0.0f, 0.9f, 0, -10,
                0, 0, 0, 1, 0
        };
        return new ColorMatrix(matrix);
    }

    private static ColorMatrix createCoolFilter() {
        float[] matrix = {
                0.9f, 0.0f, 0.1f, 0, -10,
                0.0f, 1.0f, 0.1f, 0, -5,
                0.1f, 0.0f, 1.1f, 0, 10,
                0, 0, 0, 1, 0
        };
        return new ColorMatrix(matrix);
    }

    private static ColorMatrix createVintageFilter() {
        float[] matrix = {
                1.2f, 0.0f, 0.0f, 0, -20,
                0.0f, 1.1f, 0.0f, 0, -10,
                0.0f, 0.0f, 0.8f, 0, 10,
                0, 0, 0, 1, 0
        };
        return new ColorMatrix(matrix);
    }

    private static ColorMatrix createBrightenFilter() {
        ColorMatrix cm = new ColorMatrix();
        cm.setScale(1.3f, 1.3f, 1.3f, 1f);
        return cm;
    }

    private static ColorMatrix createDarkenFilter() {
        ColorMatrix cm = new ColorMatrix();
        cm.setScale(0.7f, 0.7f, 0.7f, 1f);
        return cm;
    }

    private static ColorMatrix createHighContrastFilter() {
        float contrast = 2.0f;
        float translate = (1 - contrast) / 2;
        ColorMatrix cm = new ColorMatrix();
        cm.setScale(contrast, contrast, contrast, 1);
        cm.postConcat(new ColorMatrix(new float[]{
                1, 0, 0, 0, translate,
                0, 1, 0, 0, translate,
                0, 0, 1, 0, translate,
                0, 0, 0, 1, 0
        }));
        return cm;
    }

    private static ColorMatrix createInvertFilter() {
        float[] matrix = {
                -1, 0, 0, 0, 255,
                0, -1, 0, 0, 255,
                0, 0, -1, 0, 255,
                0, 0, 0, 1, 0
        };
        return new ColorMatrix(matrix);
    }

    private static ColorMatrix createPosterizeFilter() {
        float[] matrix = {
                0.5f, 0, 0, 0, 128,
                0, 0.5f, 0, 0, 128,
                0, 0, 0.5f, 0, 128,
                0, 0, 0, 1, 0
        };
        return new ColorMatrix(matrix);
    }

    private static ColorMatrix createRedTintFilter() {
        float[] matrix = {
                1.5f, 0.2f, 0.2f, 0, 20,
                0.2f, 0.8f, 0.2f, 0, 0,
                0.2f, 0.2f, 0.6f, 0, 0,
                0, 0, 0, 1, 0
        };
        return new ColorMatrix(matrix);
    }

    private static ColorMatrix createGreenTintFilter() {
        float[] matrix = {
                0.8f, 0.2f, 0.2f, 0, 0,
                0.2f, 1.5f, 0.2f, 0, 20,
                0.2f, 0.2f, 0.6f, 0, 0,
                0, 0, 0, 1, 0
        };
        return new ColorMatrix(matrix);
    }

    private static ColorMatrix createBlueTintFilter() {
        float[] matrix = {
                0.8f, 0.2f, 0.2f, 0, 0,
                0.2f, 0.8f, 0.2f, 0, 0,
                0.2f, 0.2f, 1.5f, 0, 20,
                0, 0, 0, 1, 0
        };
        return new ColorMatrix(matrix);
    }

    private static ColorMatrix createBoostFilter() {
        float[] matrix = {
                1.2f, 0.1f, 0.1f, 0, 15,
                0.1f, 1.2f, 0.1f, 0, 15,
                0.1f, 0.1f, 1.2f, 0, 15,
                0, 0, 0, 1, 0
        };
        return new ColorMatrix(matrix);
    }

    private static ColorMatrix createFadeFilter() {
        float[] matrix = {
                0.9f, 0.1f, 0.1f, 0, 20,
                0.1f, 0.9f, 0.1f, 0, 20,
                0.1f, 0.1f, 0.9f, 0, 20,
                0, 0, 0, 1, 0
        };
        return new ColorMatrix(matrix);
    }

    // ==================== PUBLIC METHODS ====================

    public static List<FilterDefinition> getAllFilters() {
        return new ArrayList<>(filters);
    }

    public static FilterDefinition getFilter(String name) {
        for (FilterDefinition filter : filters) {
            if (filter.name.equals(name)) {
                return filter;
            }
        }
        return null;
    }

    public static List<String> getAllFilterNames() {
        List<String> names = new ArrayList<>();
        for (FilterDefinition filter : filters) {
            names.add(filter.name);
        }
        return names;
    }
}