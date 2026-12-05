package app.cetpractice.study;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class StudyUi {
    static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    static final int HERO = 0xff174638;
    static final int HERO_INK = 0xfff5faee;
    static final int HERO_ACCENT = 0xffdaf3ba;
    static final int HERO_MUTED = 0xffbfd4c4;

    enum Symbol { BOOK, HOME, LIBRARY, REVIEW, SETTINGS, BACK, NEXT, HEADPHONES, WRITE, CLOSE, STAR }

    final Activity activity;
    final boolean dark;
    final int background;
    final int surface;
    final int ink;
    final int muted;
    final int accent;
    final int tint;
    final int border;
    final int danger;
    final int dangerTint;
    final int highlight;

    StudyUi(Activity activity, boolean dark) {
        this.activity = activity;
        this.dark = dark;
        background = dark ? 0xff111914 : 0xfff5f7f2;
        surface = dark ? 0xff1c2720 : Color.WHITE;
        ink = dark ? 0xffedf4ea : 0xff192c23;
        muted = dark ? 0xffb2c4b8 : 0xff50665a;
        accent = dark ? 0xffacf0cc : 0xff20664e;
        tint = dark ? 0xff273f33 : 0xffe5f1e8;
        border = dark ? 0xff394e40 : 0xffdde7de;
        danger = dark ? 0xffffb9a6 : 0xff9d3f30;
        dangerTint = dark ? 0xff4c2c27 : 0xffffeee8;
        highlight = dark ? 0xff5b542f : 0xffffecab;
    }

    int dp(float value) { return (int) (value * activity.getResources().getDisplayMetrics().density + .5f); }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    LinearLayout row() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    void pad(View view, int left, int top, int right, int bottom) {
        view.setPadding(dp(left), dp(top), dp(right), dp(bottom));
    }

    GradientDrawable rounded(int color, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (stroke != 0) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    void touch(View view, int color, int radius, int stroke, Runnable onClick) {
        int ripple = dark ? 0x26ffffff : 0x1920664e;
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), rounded(color, radius, stroke),
                rounded(Color.WHITE, radius, 0)));
        view.setFocusable(true);
        if (onClick != null) view.setOnClickListener(v -> onClick.run());
    }

    TextView text(CharSequence value, int size, int color, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            view.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY);
        }
        return view;
    }

    TextView title(CharSequence value, int size) {
        TextView heading = text(value, size, ink, true);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        return heading;
    }

    TextView label(CharSequence value) { return text(value, 13, muted, false); }

    TextView prose(CharSequence value, int size, boolean english) {
        TextView view = text(value, size, ink, false);
        if (english) view.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        view.setLineSpacing(dp(4), 1.04f);
        view.setTextIsSelectable(true);
        return view;
    }

    Button button(String label, boolean primary, Runnable onClick) {
        return button(label, primary ? accent : surface, primary ? background : ink, primary ? 0 : border, onClick);
    }

    Button button(String label, int fill, int color, int stroke, Runnable onClick) {
        Button button = new Button(activity);
        button.setText(label);
        button.setTextColor(color);
        button.setTextSize(15);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setStateListAnimator(null);
        button.setGravity(Gravity.CENTER);
        touch(button, fill, 14, stroke, onClick);
        pad(button, 10, 8, 10, 8);
        return button;
    }

    TextView badge(String title, int color, int fill) {
        TextView label = text(title, 12, color, true);
        label.setGravity(Gravity.CENTER);
        label.setBackground(rounded(fill, 8, 0));
        pad(label, 8, 4, 8, 4);
        return label;
    }

    View glyph(Symbol symbol, int color, int size) {
        return new Icon(activity, symbol, color, dp(size));
    }

    View iconButton(Symbol symbol, String title, Runnable onClick) {
        View glyph = glyph(symbol, ink, 22);
        glyph.setContentDescription(title);
        glyph.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        touch(glyph, surface, 14, border, onClick);
        return glyph;
    }

    LinearLayout panel(int inset) {
        LinearLayout panel = column();
        panel.setBackground(rounded(surface, 22, border));
        pad(panel, inset, inset, inset, inset);
        return panel;
    }

    void add(LinearLayout parent, View view) { parent.addView(view, new LinearLayout.LayoutParams(FILL, WRAP)); }

    void spacer(LinearLayout parent, int height) {
        parent.addView(new View(activity), new LinearLayout.LayoutParams(1, dp(height)));
    }

    void gap(LinearLayout parent, int width) {
        parent.addView(new View(activity), new LinearLayout.LayoutParams(dp(width), 1));
    }

    void weight(LinearLayout row, View child) { row.addView(child, new LinearLayout.LayoutParams(0, WRAP, 1)); }

    void stacked(LinearLayout parent, View view, int top) {
        spacer(parent, top);
        add(parent, view);
    }

    void separator(LinearLayout parent) {
        View line = new View(activity);
        line.setBackgroundColor(border);
        parent.addView(line, FILL, dp(1));
    }

    ScrollView scroll(LinearLayout body) {
        ScrollView view = new ScrollView(activity);
        view.setFillViewport(true);
        view.setClipToPadding(false);
        view.setVerticalScrollBarEnabled(false);
        view.addView(body, new ScrollView.LayoutParams(FILL, WRAP));
        return view;
    }

    EditText field(String hint, String value) {
        EditText field = new EditText(activity);
        field.setTextSize(16);
        field.setTextColor(ink);
        field.setHintTextColor(muted);
        field.setHighlightColor(highlight);
        field.setHint(hint);
        field.setText(value);
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setBackground(rounded(background, 14, border));
        pad(field, 14, 12, 14, 12);
        return field;
    }

    LinearLayout segments(String[] labels, int selected, java.util.function.IntConsumer onSelect) {
        LinearLayout container = row();
        container.setBackground(rounded(tint, 16, 0));
        pad(container, 4, 4, 4, 4);
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            boolean active = i == selected;
            Button button = button(labels[i], active ? surface : tint, active ? accent : muted, 0,
                    () -> onSelect.accept(index));
            button.setSelected(active);
            weight(container, button);
        }
        return container;
    }

    void meter(LinearLayout parent, int done, int total, int track, int active) {
        LinearLayout meter = row();
        meter.setBackground(rounded(track, 4, 0));
        float progress = total > 0 ? (float) done / total : 0;
        if (progress > 0) {
            View bar = new View(activity);
            bar.setBackground(rounded(active, 4, 0));
            meter.addView(bar, new LinearLayout.LayoutParams(0, dp(5), progress));
        }
        if (progress < 1) meter.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1 - progress));
        parent.addView(meter, FILL, dp(5));
    }

    Dialog sheet(String heading, java.util.function.BiConsumer<Dialog, LinearLayout> fill) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = column();
        GradientDrawable background = rounded(surface, 0, 0);
        float radius = dp(26);
        background.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        sheet.setBackground(background);
        pad(sheet, 20, 10, 20, 16);
        View handle = new View(activity);
        handle.setBackground(rounded(border, 3, 0));
        LinearLayout.LayoutParams handlePlacement = new LinearLayout.LayoutParams(dp(34), dp(4));
        handlePlacement.gravity = Gravity.CENTER_HORIZONTAL;
        sheet.addView(handle, handlePlacement);
        spacer(sheet, 8);
        LinearLayout header = row();
        weight(header, title(heading, 22));
        header.addView(iconButton(Symbol.CLOSE, "关闭", dialog::dismiss));
        add(sheet, header);
        spacer(sheet, 10);
        LinearLayout body = column();
        body.setFocusableInTouchMode(true);
        int available = activity.getWindow().getDecorView().getHeight();
        int maxHeight = Math.max(dp(220), (int) (available * .74));
        ScrollView scroll = new ScrollView(activity) {
            @Override protected void onMeasure(int width, int height) {
                int limit = android.view.View.MeasureSpec.getMode(height) == android.view.View.MeasureSpec.UNSPECIFIED
                        ? maxHeight : Math.min(maxHeight, android.view.View.MeasureSpec.getSize(height));
                super.onMeasure(width, android.view.View.MeasureSpec.makeMeasureSpec(limit, android.view.View.MeasureSpec.AT_MOST));
            }
        };
        scroll.addView(body, FILL, WRAP);
        sheet.addView(scroll, FILL, WRAP);
        dialog.setContentView(sheet);
        fill.accept(dialog, body);
        body.requestFocus();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setGravity(Gravity.BOTTOM);
            window.setDimAmount(.45f);
            window.setNavigationBarColor(surface);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            if (!dark) window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        dialog.show();
        if (window != null) window.setLayout(FILL, WRAP);
        return dialog;
    }

    private static final class Icon extends View {
        private final Symbol symbol;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int size;

        Icon(Activity activity, Symbol symbol, int color, int size) {
            super(activity);
            this.symbol = symbol;
            this.size = size;
            paint.setColor(color);
            paint.setStrokeWidth(1.65f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.save();
            canvas.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f);
            canvas.scale(size / 24f, size / 24f);
            switch (symbol) {
                case BOOK -> {
                    path(canvas, 12,19, 9,17, 3,17, 3,5, 8,5, 12,7, 16,5, 21,5, 21,17, 15,17, 12,19, 12,7);
                    path(canvas, 6,9, 8,9, 10,10);
                    path(canvas, 14,10, 16,9, 18,9);
                }
                case HOME -> path(canvas, 3,11, 12,3, 21,11, 19,11, 19,20, 14,20, 14,14, 10,14, 10,20, 5,20, 5,11, 3,11);
                case LIBRARY -> {
                    canvas.drawRoundRect(3,4,9,20,1,1,paint);
                    canvas.drawRoundRect(9,4,15,20,1,1,paint);
                    path(canvas, 15,6, 19,5, 22,19, 17,20, 15,10);
                }
                case REVIEW -> {
                    canvas.drawArc(4,4,20,20,-140,290,false,paint);
                    path(canvas, 3,5, 5,10, 10,8);
                    path(canvas, 12,8, 12,12, 15,14);
                }
                case SETTINGS -> {
                    canvas.drawCircle(12, 12, 4, paint);
                    canvas.drawCircle(12, 12, 9, paint);
                    path(canvas, 12,1, 12,3);
                    path(canvas, 12,21, 12,23);
                    path(canvas, 1,12, 3,12);
                    path(canvas, 21,12, 23,12);
                    path(canvas, 4,4, 6,6);
                    path(canvas, 18,18, 20,20);
                    path(canvas, 4,20, 6,18);
                    path(canvas, 18,6, 20,4);
                }
                case BACK -> { path(canvas, 13,5, 6,12, 13,19); path(canvas, 6,12, 21,12); }
                case NEXT -> path(canvas, 9,5, 16,12, 9,19);
                case HEADPHONES -> {
                    canvas.drawArc(4,3,20,21,180,180,false,paint);
                    canvas.drawRoundRect(4,11,8,20,2,2,paint);
                    canvas.drawRoundRect(16,11,20,20,2,2,paint);
                }
                case WRITE -> {
                    path(canvas, 3,21, 4,16, 16,4, 20,8, 8,20, 3,21);
                    path(canvas, 13,7, 17,11);
                }
                case CLOSE -> { path(canvas, 6,6, 18,18); path(canvas, 6,18, 18,6); }
                case STAR -> path(canvas, 12,3, 15,9, 21,10, 17,14, 18,21, 12,18, 6,21, 7,14, 3,10, 9,9, 12,3);
            }
            canvas.restore();
        }

        private void path(Canvas canvas, float... points) {
            Path path = new Path();
            path.moveTo(points[0], points[1]);
            for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
            canvas.drawPath(path, paint);
        }
    }
}
