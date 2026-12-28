package com.thxc.recomp;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.ArrayList;

/** All tiles share the tallest wrapped caption. Artwork never sets the size. */
final class ThemeGrid extends ViewGroup {
    private final int gap, preview;
    private final ArrayList<TextView> captions = new ArrayList<>();
    private int columns, tileWidth, tileHeight;

    ThemeGrid(Context context, int gap, int preview) {
        super(context);
        this.gap = gap;
        this.preview = preview;
    }

    void addTile(FrameLayout tile, TextView caption) {
        captions.add(caption);
        tile.addView(caption, new FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM));
        addView(tile, new LayoutParams(-2, -2));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        float density = getResources().getDisplayMetrics().density;
        columns = LauncherGrid.themeColumns(Math.round(width / density), getResources().getConfiguration().fontScale);
        tileWidth = Math.max(1, (width - gap * (columns - 1)) / columns);
        int exactWidth = MeasureSpec.makeMeasureSpec(tileWidth, MeasureSpec.EXACTLY);
        int captionHeight = 0;
        for (TextView caption : captions) {
            caption.getLayoutParams().height = LayoutParams.WRAP_CONTENT;
            caption.measure(exactWidth, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            captionHeight = Math.max(captionHeight, caption.getMeasuredHeight());
        }
        tileHeight = preview + captionHeight;
        for (int i = 0; i < getChildCount(); i++) {
            captions.get(i).getLayoutParams().height = captionHeight;
            getChildAt(i).measure(exactWidth, MeasureSpec.makeMeasureSpec(tileHeight, MeasureSpec.EXACTLY));
        }
        int rows = (getChildCount() + columns - 1) / columns;
        setMeasuredDimension(width, resolveSize(Math.max(0, rows * (tileHeight + gap) - gap), heightSpec));
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        for (int i = 0; i < getChildCount(); i++) {
            int col = i % columns;
            if (getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) col = columns - 1 - col;
            int x = col * (tileWidth + gap), y = i / columns * (tileHeight + gap);
            getChildAt(i).layout(x, y, x + tileWidth, y + tileHeight);
        }
    }
}
