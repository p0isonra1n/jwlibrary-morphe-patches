package app.jwlibrary.extension.highlights;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.widget.EditText;
import android.widget.Toast;

import app.jwlibrary.extension.tauri.TauriWebBridge;

/**
 * Dialog activity allowing users to customize the 6 extra highlight/underline palette colors.
 */
public final class CustomPaletteActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        showPaletteDialog();
    }

    private ContextThemeWrapper themedContext() {
        boolean isNight = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int theme = isNight
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
        return new ContextThemeWrapper(this, theme);
    }

    private void showPaletteDialog() {
        final ExtraHighlightPalette.ColorSpec[] specs = ExtraHighlightPalette.EXTRA_COLORS;
        String[] items = new String[specs.length];
        for (int i = 0; i < specs.length; i++) {
            String hex = ExtraHighlightStore.getCustomHex(this, specs[i].id);
            items[i] = specs[i].name + "  (" + hex + ")";
        }

        new AlertDialog.Builder(themedContext())
                .setTitle("Customize Highlight Palette")
                .setItems(items, (d, which) -> showEditHexDialog(specs[which]))
                .setNeutralButton("Reset Defaults", (d, w) -> {
                    ExtraHighlightStore.resetCustomPalette(this);
                    Toast.makeText(this, "Highlight palette reset to defaults", Toast.LENGTH_SHORT).show();
                    TauriWebBridge.refreshWebView(this);
                    finish();
                })
                .setNegativeButton("Close", (d, w) -> {
                    TauriWebBridge.refreshWebView(this);
                    finish();
                })
                .setOnCancelListener(d -> {
                    TauriWebBridge.refreshWebView(this);
                    finish();
                })
                .show();
    }

    private void showEditHexDialog(final ExtraHighlightPalette.ColorSpec spec) {
        final EditText input = new EditText(themedContext());
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        input.setHint("#RRGGBB");
        input.setText(ExtraHighlightStore.getCustomHex(this, spec.id));
        input.setSelection(input.getText().length());

        new AlertDialog.Builder(themedContext())
                .setTitle("Edit " + spec.name + " Color")
                .setMessage("Enter a 6-digit hex color code (e.g. #E54D4D):")
                .setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    String raw = input.getText().toString().trim();
                    if (!raw.startsWith("#")) raw = "#" + raw;
                    if (!raw.matches("^#[0-9A-Fa-f]{6}$")) {
                        Toast.makeText(this, "Invalid hex color. Use format #RRGGBB", Toast.LENGTH_SHORT).show();
                        showEditHexDialog(spec);
                        return;
                    }
                    ExtraHighlightStore.setCustomHex(this, spec.id, raw);
                    Toast.makeText(this, spec.name + " updated to " + raw.toUpperCase(), Toast.LENGTH_SHORT).show();
                    TauriWebBridge.refreshWebView(this);
                    showPaletteDialog();
                })
                .setNegativeButton("Cancel", (d, w) -> showPaletteDialog())
                .setOnCancelListener(d -> showPaletteDialog())
                .show();
    }
}
