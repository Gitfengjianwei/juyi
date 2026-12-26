package dev.codex.pickup;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

record ScreenText(String text, Rect bounds, AccessibilityNodeInfo node) {
    int x() { return bounds.left; }
    int y() { return bounds.centerY(); }

    static String compact(String value) {
        return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFKC)
            .replaceAll("[\\s\\p{Z}]+", "");
    }

    static List<ScreenText> fromNodes(AccessibilityNodeInfo root) {
        var result = new LinkedHashMap<String, ScreenText>();
        collect(root, result, 0);
        var rows = new ArrayList<>(result.values());
        rows.sort(Comparator.comparingInt(ScreenText::y).thenComparingInt(ScreenText::x));
        return rows;
    }

    private static void collect(AccessibilityNodeInfo node, LinkedHashMap<String, ScreenText> result, int depth) {
        if (node == null || depth > 80 || result.size() >= 1500) return;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (node.isVisibleToUser() && !bounds.isEmpty()) {
            add(node.getText(), bounds, node, result);
            add(node.getContentDescription(), bounds, node, result);
        }
        for (int i = 0; i < node.getChildCount(); i++) collect(node.getChild(i), result, depth + 1);
    }

    private static void add(CharSequence value, Rect bounds, AccessibilityNodeInfo node, LinkedHashMap<String, ScreenText> result) {
        if (value == null || value.toString().isBlank()) return;
        String text = value.toString().trim();
        result.putIfAbsent(text + "\n" + bounds.flattenToString(), new ScreenText(text, bounds, node));
    }
}
