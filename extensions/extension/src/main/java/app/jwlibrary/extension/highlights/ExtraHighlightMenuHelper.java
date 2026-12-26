package app.jwlibrary.extension.highlights;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.lang.reflect.Method;
import java.util.WeakHashMap;

/**
 * Adds a second row of 6 additional highlight color swatches to JW Library's floating
 * LibraryContextMenu without modifying any native enum constants or breaking .jwlibrary backups.
 */
public final class ExtraHighlightMenuHelper {

    private static final String TAG = "JwExtraHighlights";

    private static final class MenuState {
        LinearLayout extraRow;
        ImageView[] swatches;
        ImageView firstNativeSwatch;
        ImageView[] nativeSwatches;
        int[] nativeUnselectedDrawables;
        String currentGuid;
    }

    private static final WeakHashMap<View, MenuState> MENU_STATES = new WeakHashMap<>();
    private static volatile boolean internalExtraClick = false;
    private static volatile Method cachedSetUserMarkColorMethod;

    private ExtraHighlightMenuHelper() {
    }

    /**
     * Hook called at the end of LibraryContextMenu.onFinishInflate().
     */
    public static void onFinishInflate(final FrameLayout menu) {
        if (menu == null) {
            return;
        }
        try {
            Context ctx = menu.getContext();
            ExtraHighlightStore.init(ctx);
            if (MENU_STATES.containsKey(menu)) {
                return;
            }

            Resources res = ctx.getResources();
            String pkg = ctx.getPackageName();
            int groupId = res.getIdentifier("selection_highlighter_group", "id", pkg);
            if (groupId == 0) {
                return;
            }
            View groupView = menu.findViewById(groupId);
            if (!(groupView instanceof LinearLayout)) {
                return;
            }
            LinearLayout highlighterGroup = (LinearLayout) groupView;

            // Move existing horizontal children into row1, then append row2 underneath.
            LinearLayout row1 = new LinearLayout(ctx);
            row1.setOrientation(LinearLayout.HORIZONTAL);
            row1.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ));
            while (highlighterGroup.getChildCount() > 0) {
                View child = highlighterGroup.getChildAt(0);
                highlighterGroup.removeViewAt(0);
                row1.addView(child);
            }

            highlighterGroup.setOrientation(LinearLayout.VERTICAL);
            highlighterGroup.addView(row1);

            LinearLayout row2 = new LinearLayout(ctx);
            row2.setOrientation(LinearLayout.HORIZONTAL);
            row2.setGravity(Gravity.CENTER_HORIZONTAL);
            row2.setVisibility(View.GONE);
            row2.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ));

            MenuState state = new MenuState();
            state.extraRow = row2;
            state.swatches = new ImageView[ExtraHighlightPalette.EXTRA_COLORS.length];
            state.nativeSwatches = new ImageView[6];
            state.nativeUnselectedDrawables = new int[6];

            for (int i = 0; i < 6; i++) {
                int id = res.getIdentifier("selection_highlight_" + (i + 1), "id", pkg);
                if (id != 0) {
                    View v = menu.findViewById(id);
                    if (v instanceof ImageView) {
                        state.nativeSwatches[i] = (ImageView) v;
                        if (i == 0) {
                            state.firstNativeSwatch = (ImageView) v;
                        }
                    }
                }
                state.nativeUnselectedDrawables[i] = res.getIdentifier("highlight" + (i + 1), "drawable", pkg);
            }

            int padPx = dp(ctx, 10);
            int selectableBg = resolveSelectableItemBackground(ctx);

            for (int i = 0; i < ExtraHighlightPalette.EXTRA_COLORS.length; i++) {
                final ExtraHighlightPalette.ColorSpec spec = ExtraHighlightPalette.EXTRA_COLORS[i];
                ImageView swatch = new ImageView(ctx);
                swatch.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ));
                swatch.setPadding(padPx, padPx, padPx, padPx);
                if (selectableBg != 0) {
                    swatch.setBackgroundResource(selectableBg);
                }
                swatch.setContentDescription(spec.name);
                swatch.setImageDrawable(buildSwatchDrawable(ctx, spec, false));
                swatch.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        onExtraSwatchClicked(menu, spec);
                    }
                });
                state.swatches[i] = swatch;
                row2.addView(swatch);
            }

            highlighterGroup.addView(row2);
            MENU_STATES.put(menu, state);
        } catch (Throwable t) {
            Log.w(TAG, "onFinishInflate hook failed", t);
        }
    }

    /**
     * Hook called at the end of LibraryContextMenu._set_user_mark_menu_to_highlight_or_selection(boolean).
     */
    public static void updateExtraRowVisibility(FrameLayout menu, String selectedGuid) {
        if (menu == null) {
            return;
        }
        MenuState state = MENU_STATES.get(menu);
        if (state == null || state.extraRow == null) {
            return;
        }
        state.currentGuid = selectedGuid;
        boolean showExtra = state.firstNativeSwatch != null
            && state.firstNativeSwatch.getVisibility() == View.VISIBLE;
        state.extraRow.setVisibility(showExtra ? View.VISIBLE : View.GONE);
    }

    /**
     * Hook called at the end of LibraryContextMenu._mark_selected_highlight().
     */
    public static void markSelectedHighlight(FrameLayout menu, String selectedGuid) {
        if (menu == null) {
            return;
        }
        MenuState state = MENU_STATES.get(menu);
        if (state == null || state.swatches == null) {
            return;
        }
        state.currentGuid = selectedGuid;

        Context ctx = menu.getContext();
        int activeExtraColor = ExtraHighlightStore.getColor(ctx, selectedGuid);

        for (int i = 0; i < ExtraHighlightPalette.EXTRA_COLORS.length; i++) {
            ExtraHighlightPalette.ColorSpec spec = ExtraHighlightPalette.EXTRA_COLORS[i];
            ImageView swatch = state.swatches[i];
            if (swatch != null) {
                swatch.setImageDrawable(buildSwatchDrawable(ctx, spec, spec.id == activeExtraColor));
            }
        }

        // If an extra color is active on this highlight, unselect all 6 native swatches so only
        // the active extra swatch displays the selection ring.
        if (ExtraHighlightPalette.isExtraColor(activeExtraColor) && state.nativeSwatches != null) {
            for (int i = 0; i < state.nativeSwatches.length; i++) {
                ImageView nativeSwatch = state.nativeSwatches[i];
                int drawableId = state.nativeUnselectedDrawables[i];
                if (nativeSwatch != null && drawableId != 0) {
                    nativeSwatch.setImageResource(drawableId);
                }
            }
        }
    }

    /**
     * Hook called at the start of LibraryContextMenu.setUserMarkColor(int).
     */
    public static void onNativeColorSelected(FrameLayout menu, String selectedGuid, int colorIndex) {
        if (menu == null || internalExtraClick) {
            return;
        }
        Context ctx = menu.getContext();
        ExtraHighlightStore.clearPendingAndLastExtraColor(ctx);
        ExtraHighlightWebBridge.notifyPendingColor(0);

        if (selectedGuid != null && !selectedGuid.isEmpty()) {
            int previousExtra = ExtraHighlightStore.getColor(ctx, selectedGuid);
            if (previousExtra > 0) {
                ExtraHighlightStore.clearColor(ctx, selectedGuid);
                // Force immediate WebView redraw in case colorIndex matches the previous fallback color.
                ExtraHighlightWebBridge.notifyColorChanged(selectedGuid, colorIndex);
            }
        }
    }

    private static void onExtraSwatchClicked(FrameLayout menu, ExtraHighlightPalette.ColorSpec spec) {
        Context ctx = menu.getContext();
        MenuState state = MENU_STATES.get(menu);
        String guid = state != null ? state.currentGuid : null;

        if (guid != null && !guid.isEmpty()) {
            ExtraHighlightStore.setColor(ctx, guid, spec.id);
            ExtraHighlightWebBridge.notifyColorChanged(guid, spec.id);
        } else {
            ExtraHighlightStore.setPendingExtraColor(ctx, spec.id);
            ExtraHighlightWebBridge.notifyPendingColor(spec.id);
        }

        internalExtraClick = true;
        try {
            invokeSetUserMarkColor(menu, spec.fallbackBaseColor);
        } finally {
            internalExtraClick = false;
        }
    }

    private static void invokeSetUserMarkColor(FrameLayout menu, int baseColorIndex) {
        try {
            Method m = cachedSetUserMarkColorMethod;
            if (m == null) {
                m = menu.getClass().getDeclaredMethod("setUserMarkColor", int.class);
                m.setAccessible(true);
                cachedSetUserMarkColorMethod = m;
            }
            m.invoke(menu, baseColorIndex);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to invoke setUserMarkColor", t);
        }
    }

    private static Drawable buildSwatchDrawable(
        Context ctx,
        ExtraHighlightPalette.ColorSpec spec,
        boolean selected
    ) {
        boolean isNight = (ctx.getResources().getConfiguration().uiMode
            & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int fillColor = isNight ? spec.swatchDarkArgb : spec.swatchLightArgb;
        int sizePx = dp(ctx, 24);

        if (!selected) {
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setSize(sizePx, sizePx);
            circle.setColor(fillColor);
            return circle;
        }

        int ringColor = isNight ? 0xFFE0E0E0 : 0xFF424242;
        GradientDrawable outerRing = new GradientDrawable();
        outerRing.setShape(GradientDrawable.OVAL);
        outerRing.setSize(sizePx, sizePx);
        outerRing.setColor(0x00000000);
        outerRing.setStroke(dp(ctx, 2), ringColor);

        GradientDrawable innerCircle = new GradientDrawable();
        innerCircle.setShape(GradientDrawable.OVAL);
        innerCircle.setColor(fillColor);

        LayerDrawable layers = new LayerDrawable(new Drawable[] { outerRing, innerCircle });
        int inset = dp(ctx, 4);
        layers.setLayerInset(1, inset, inset, inset, inset);
        return layers;
    }

    private static int resolveSelectableItemBackground(Context ctx) {
        TypedValue outValue = new TypedValue();
        if (ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)) {
            return outValue.resourceId;
        }
        if (ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
            return outValue.resourceId;
        }
        return 0;
    }

    private static int dp(Context ctx, int dp) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            ctx.getResources().getDisplayMetrics()
        ));
    }
}
