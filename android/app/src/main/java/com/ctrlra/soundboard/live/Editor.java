package com.ctrlra.soundboard.live;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

final class Editor {
    private static final int PANEL = 0xff20222b;
    private static final int FIELD = 0xff292c38;
    private static final int TEXT = 0xfff5f6fb;
    private static final int MUTED = 0xffb7bbc9;
    private static final int ACCENT = 0xff656ff4;
    private static final int PRIMARY = 0xff515bdc;
    private static final int DANGER = 0xffffa6ad;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final String[] SECTIONS = {"server", "custom"};
    private static final String[] SECTION_NAMES = {"Звуки сервера CTRL_RA", "Мои звуки"};

    private final Panel host;
    private final Clip original;
    private final Clip edited;
    private final String[] categoryValues;
    private final String[] categoryNames;

    private Dialog dialog;
    private EditText name;
    private SeekBar volume;
    private SeekBar speed;
    private CheckBox loop;
    private TextView audioStatus;
    private Button audioButton;
    private ImageView image;
    private Button resetImage;
    private int audioRequest;
    private int imageRequest;

    Editor(Panel host, Clip originalOrNull, List<String> categories, String defaultCategory) {
        this.host = host;
        original = originalOrNull;
        edited = original == null ? new Clip() : original.copy();
        List<String> values = new ArrayList<>();
        values.add("");
        for (String category : categories) {
            if (category != null && !values.contains(category)) {
                values.add(category);
            }
        }
        categoryValues = values.toArray(new String[0]);
        categoryNames = categoryValues.clone();
        categoryNames[0] = "Без категории";

        if (original == null) {
            edited.id = UUID.randomUUID().toString();
            edited.section = SECTIONS[1];
            edited.category = categoryValues[indexOf(categoryValues, defaultCategory, 0)];
        }
    }

    void show() {
        dialog = new Dialog(host);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(false);

        LinearLayout form = column();
        form.setFocusableInTouchMode(true);
        form.setPadding(dp(18), dp(16), dp(18), dp(18));

        TextView title = label(original == null ? "Добавить звук" : "Редактировать звук", 22, TEXT);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setAccessibilityHeading(true);
        add(form, title, 0);

        name = new EditText(host);
        name.setId(View.generateViewId());
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        name.setText(edited.name);
        name.setTextSize(16);
        name.setTextColor(TEXT);
        name.setHintTextColor(MUTED);
        name.setHint("Название звука");
        name.setMinHeight(dp(48));
        name.setPadding(dp(12), dp(8), dp(12), dp(8));
        name.setBackground(shape(FIELD, 10));
        fieldLabel(form, "Название", name);
        add(form, name, 5);

        int section = indexOf(SECTIONS, edited.section, 1);
        edited.section = SECTIONS[section];
        selector(form, "Раздел", SECTION_NAMES, section, index -> edited.section = SECTIONS[index]);
        int category = indexOf(categoryValues, edited.category, 0);
        edited.category = categoryValues[category];
        selector(form, "Категория", categoryNames, category, index -> edited.category = categoryValues[index]);

        int startVolume = Math.round(edited.volume * 100);
        int startSpeed = Math.round(edited.speed * 100);
        volume = slider(form, "Громкость звука", 0, 100, startVolume, value -> value + " %");
        NumberFormat speedFormat = NumberFormat.getNumberInstance(Locale.forLanguageTag("ru-RU"));
        speedFormat.setMaximumFractionDigits(2);
        speed = slider(form, "Скорость", 50, 200, startSpeed,
                value -> speedFormat.format(value / 100.0) + "×");

        loop = new CheckBox(host);
        loop.setText("Повторять по кругу");
        loop.setTextColor(TEXT);
        loop.setTextSize(15);
        loop.setMinHeight(dp(48));
        loop.setButtonTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}}, new int[]{ACCENT, MUTED}));
        loop.setChecked(edited.loop);
        add(form, loop, 0);

        audioButton = button("", FIELD, TEXT);
        audioButton.setId(View.generateViewId());
        fieldLabel(form, "Аудиофайл", audioButton);
        audioStatus = label("", 13, MUTED);
        audioStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(form, audioStatus, 4);
        add(form, audioButton, 6);
        audioButton.setOnClickListener(v -> chooseAudio());
        updateAudio(false);

        add(form, label("Иконка", 14, MUTED), 14);
        LinearLayout imageRow = row();
        imageRow.setGravity(Gravity.CENTER_VERTICAL);
        image = new ImageView(host);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(shape(FIELD, 10));
        image.setClipToOutline(true);
        imageRow.addView(image, new LinearLayout.LayoutParams(dp(64), dp(64)));
        LinearLayout imageControls = column();
        LinearLayout.LayoutParams controlsSize = new LinearLayout.LayoutParams(0, WRAP, 1);
        controlsSize.leftMargin = dp(10);
        imageRow.addView(imageControls, controlsSize);
        Button chooseImage = button("Выбрать иконку", FIELD, TEXT);
        chooseImage.setOnClickListener(v -> chooseImage());
        add(imageControls, chooseImage, 0);
        resetImage = button("Сбросить иконку", PANEL, TEXT);
        resetImage.setOnClickListener(v -> {
            imageRequest++;
            edited.image = original == null ? null : edited.defaultImage;
            updateImage();
        });
        add(imageControls, resetImage, 2);
        add(form, imageRow, 5);
        updateImage();

        if (original != null) {
            Button share = button("Поделиться WAV", FIELD, TEXT);
            share.setVisibility(original.audioSize()>0 ? View.VISIBLE : View.GONE);
            share.setOnClickListener(v -> host.share(original));
            add(form, share, 14);

            Button delete = button("Удалить звук", PANEL, DANGER);
            delete.setOnClickListener(v -> confirmDelete());
            add(form, delete, 3);
        }

        LinearLayout actions = row();
        Button cancel = button("Отмена", FIELD, TEXT);
        cancel.setOnClickListener(v -> dialog.dismiss());
        actions.addView(cancel, new LinearLayout.LayoutParams(0, WRAP, 1));
        Button save = button("Сохранить", PRIMARY, Color.WHITE);
        save.setOnClickListener(v -> save());
        LinearLayout.LayoutParams saveSize = new LinearLayout.LayoutParams(0, WRAP, 1);
        saveSize.leftMargin = dp(8);
        actions.addView(save, saveSize);
        add(form, actions, 14);

        ScrollView scroll = new ScrollView(host);
        scroll.setBackground(shape(PANEL, 18));
        scroll.setClipToOutline(true);
        scroll.addView(form, new ScrollView.LayoutParams(MATCH, WRAP));
        dialog.setContentView(scroll);
        form.requestFocus();

        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
        int screenWidth = host.getResources().getDisplayMetrics().widthPixels;
        window.setLayout(Math.min(dp(520), screenWidth - dp(24)), WRAP);
    }

    private void save() {
        String title = name.getText().toString().trim();
        if (title.isEmpty()) {
            name.requestFocus();
            name.setError("Введите название звука");
            return;
        }
        if (edited.audioSize()==0) {
            audioStatus.setTextColor(DANGER);
            audioStatus.setText("Выберите аудиофайл");
            audioButton.requestFocus();
            audioButton.requestRectangleOnScreen(new Rect(
                    0, -dp(28), audioButton.getWidth(), audioButton.getHeight()));
            return;
        }

        edited.name = title;
        if (volume.getProgress() != Math.round(edited.volume * 100)) {
            edited.volume = volume.getProgress() / 100f;
        }
        if (speed.getProgress() != Math.round(edited.speed * 100)) {
            edited.speed = speed.getProgress() / 100f;
        }
        edited.loop = loop.isChecked();
        if (original == null) {
            edited.defaultImage = edited.image;
        }
        if (host.commit(original, edited.copy())) {
            dialog.dismiss();
        }
    }

    private void confirmDelete() {
        AlertDialog confirm = new AlertDialog.Builder(host)
                .setTitle("Удалить звук?")
                .setMessage("«" + original.name + "» будет удалён из библиотеки.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Удалить", (d, which) -> {
                    host.deleteClip(original);
                    dialog.dismiss();
                })
                .create();
        confirm.show();
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(DANGER);
    }

    private void chooseAudio() {
        int request = ++audioRequest;
        host.pickAudio(uri -> {
            if (uri == null || !active() || request != audioRequest) {
                return;
            }
            host.importAudio(uri, bytes -> host.runOnUiThread(() -> {
                if (active() && request == audioRequest && hasData(bytes)) {
                    edited.mapped=null;edited.asset=null;edited.wav = bytes;
                    updateAudio(true);
                }
            }));
        });
    }

    private void chooseImage() {
        int request = ++imageRequest;
        host.pickImage(uri -> {
            if (uri == null || !active() || request != imageRequest) {
                return;
            }
            host.importImage(uri, bytes -> host.runOnUiThread(() -> {
                if (active() && request == imageRequest && hasData(bytes)) {
                    edited.image = bytes;
                    updateImage();
                }
            }));
        });
    }

    private boolean active() {
        return dialog.isShowing() && !host.isFinishing() && !host.isDestroyed();
    }

    private void updateAudio(boolean replaced) {
        boolean attached = edited.audioSize()>0;
        audioButton.setText(attached ? "Заменить аудиофайл" : "Выбрать аудиофайл");
        audioStatus.setTextColor(MUTED);
        if (replaced) {
            audioStatus.setText("Новый WAV готов к сохранению");
        } else {
            audioStatus.setText(attached ? "Аудиофайл WAV прикреплён" : "Аудиофайл не выбран");
        }
    }

    private void updateImage() {
        byte[] bytes = edited.image;
        if (hasData(bytes)) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            int side = Math.max(options.outWidth, options.outHeight);
            while (side / options.inSampleSize > dp(128)) {
                options.inSampleSize *= 2;
            }
            image.setPadding(0, 0, 0, 0);
            image.setImageBitmap(BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options));
            image.setContentDescription("Текущая иконка звука");
        } else {
            image.setPadding(dp(16), dp(16), dp(16), dp(16));
            image.setImageResource(android.R.drawable.ic_menu_gallery);
            image.setContentDescription("Иконка не выбрана");
        }
        boolean canReset = original == null ? hasData(edited.image)
                : !Arrays.equals(edited.image, edited.defaultImage);
        resetImage.setEnabled(canReset);
        resetImage.setAlpha(canReset ? 1f : .45f);
    }

    private void selector(LinearLayout form, String title, String[] choices, int selected,
                          IntConsumer onSelect) {
        Button button = button(choices[selected] + "  ▾", FIELD, TEXT);
        button.setId(View.generateViewId());
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        int[] current = {selected};
        button.setOnClickListener(v -> new AlertDialog.Builder(host)
                .setTitle(title)
                .setSingleChoiceItems(choices, current[0], (choiceDialog, index) -> {
                    current[0] = index;
                    button.setText(choices[index] + "  ▾");
                    onSelect.accept(index);
                    choiceDialog.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show());
        fieldLabel(form, title, button);
        add(form, button, 5);
    }

    private SeekBar slider(LinearLayout form, String title, int minimum, int maximum, int initial,
                           IntFunction<String> formatValue) {
        LinearLayout heading = row();
        TextView titleView = label(title, 14, MUTED);
        heading.addView(titleView, new LinearLayout.LayoutParams(0, WRAP, 1));
        TextView value = label("", 14, TEXT);
        heading.addView(value);
        add(form, heading, 12);

        SeekBar slider = new SeekBar(host);
        slider.setId(View.generateViewId());
        titleView.setLabelFor(slider.getId());
        slider.setMin(minimum);
        slider.setMax(maximum);
        slider.setProgress(Math.max(minimum, Math.min(maximum, initial)));
        slider.setProgressTintList(ColorStateList.valueOf(ACCENT));
        slider.setThumbTintList(ColorStateList.valueOf(0xff9aa3ff));
        value.setText(formatValue.apply(slider.getProgress()));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                value.setText(formatValue.apply(progress));
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        form.addView(slider, new LinearLayout.LayoutParams(MATCH, dp(36)));
        return slider;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(host);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(host);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        return layout;
    }

    private void fieldLabel(LinearLayout form, String text, View field) {
        TextView label = label(text, 14, MUTED);
        label.setLabelFor(field.getId());
        add(form, label, 12);
    }

    private TextView label(String text, int size, int color) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private Button button(String text, int background, int foreground) {
        Button button = new Button(host);
        button.setAllCaps(false);
        button.setText(text);
        button.setTextSize(14);
        button.setTextColor(foreground);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(10), dp(6), dp(10), dp(6));
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x20ffffff), shape(background, 10), null));
        return button;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private void add(LinearLayout container, View view, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.topMargin = dp(topMargin);
        container.addView(view, params);
    }

    private int dp(int value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
    }

    private static boolean hasData(byte[] bytes) {
        return bytes != null && bytes.length > 0;
    }

    private static int indexOf(String[] values, String value, int fallback) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value)) {
                return i;
            }
        }
        return fallback;
    }
}
