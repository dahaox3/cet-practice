package app.cetpractice.study;

import static app.cetpractice.study.QuestionBank.FULL;
import static app.cetpractice.study.QuestionBank.READING;
import static app.cetpractice.study.QuestionBank.SINGLE;
import static app.cetpractice.study.QuestionBank.SUBJECTIVE;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

import app.cetpractice.study.QuestionBank.Exam;
import app.cetpractice.study.QuestionBank.Paper;
import app.cetpractice.study.QuestionBank.Question;
import app.cetpractice.study.StudyStore.Attempt;
import app.cetpractice.study.StudyUi.Symbol;

public final class MainActivity extends Activity {
    private static final int OPEN_BANK = 10;
    private static final int OPEN_BACKUP = 11;
    private static final int SAVE_BACKUP = 12;
    private static final String LIBRARY = "active-library";
    private static final String[] REVIEW_TABS = {"错题", "收藏", "笔记", "标记", "记录"};
    private static final String[] SCOPE_OPTIONS = {FULL, "listening", READING, SUBJECTIVE};

    private enum Page { HOME, LIBRARY, REVIEW, SETTINGS, PAPER, PRACTICE, RESULT, QUESTION }

    private record Screen(Page page, String key, long attempt, int index, boolean showMaterial) {
        static Screen page(Page page) { return new Screen(page, "", 0, -1, false); }
        static Screen paper(String key) { return new Screen(Page.PAPER, key, 0, -1, false); }
        static Screen practice(long id, int index) { return new Screen(Page.PRACTICE, "", id, index, false); }
        static Screen result(long id) { return new Screen(Page.RESULT, "", id, -1, false); }
        static Screen question(String uid, boolean material) { return new Screen(Page.QUESTION, uid, 0, -1, material); }

        Bundle save() {
            Bundle data = new Bundle();
            data.putString("page", page.name());
            data.putString("key", key);
            data.putLong("attempt", attempt);
            data.putInt("index", index);
            data.putBoolean("material", showMaterial);
            return data;
        }

        static Screen restore(Bundle data) {
            if (data == null) return page(Page.HOME);
            return new Screen(Page.valueOf(data.getString("page", "HOME")), data.getString("key", ""),
                    data.getLong("attempt"), data.getInt("index", -1), data.getBoolean("material"));
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Deque<Screen> history = new ArrayDeque<>();
    private final Map<Page, Integer> scrollPositions = new java.util.EnumMap<>(Page.class);
    private SharedPreferences preferences;
    private StudyStore store;
    private QuestionBank bank;
    private File bankDirectory;
    private File libraryRoot;
    private StudyUi ui;
    private LinearLayout root;
    private ScrollView scroll;
    private PracticeScreen practice;
    private Screen screen = Screen.page(Page.HOME);
    private Exam exam;
    private int year;
    private int track = -1;
    private String scope = FULL;
    private int reviewTab;
    private int reviewLimit = 40;
    private ArchiveImporter.Transfer transfer;
    private boolean backupBusy;
    private String importMessage = "";
    private int importPercent;
    private TextView importStatus;
    private ProgressBar importBar;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        preferences = getSharedPreferences("study", MODE_PRIVATE);
        store = new StudyStore(this);
        exam = Exam.from(preferences.getString("exam", "cet4"));
        libraryRoot = new File(getNoBackupFilesDir(), "libraries");
        restoreLibrary();
        if (saved != null) {
            screen = Screen.restore(saved.getBundle("screen"));
            ArrayList<Bundle> previous = saved.getParcelableArrayList("history");
            if (previous != null) for (Bundle item : previous) history.addLast(Screen.restore(item));
            year = saved.getInt("year");
            scope = saved.getString("scope", FULL);
            track = saved.getInt("track", -1);
            reviewTab = saved.getInt("review");
        }
        updatePalette();
        root = ui.column();
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, value) -> {
                Insets bars = value.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets keyboard = value.getInsets(WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard.bottom));
                if (practice != null) practice.keyboardVisible(value.isVisible(WindowInsets.Type.ime()));
                return WindowInsets.CONSUMED;
            });
        }
        setContentView(root);
        render();
    }

    private void restoreLibrary() {
        String active = preferences.getString(LIBRARY, "");
        File[] folders = libraryRoot.listFiles();
        if (folders == null) return;
        for (File folder : folders) {
            if (folder.getName().equals(active)) {
                try {
                    bank = new QuestionBank(this, folder);
                    bankDirectory = folder;
                } catch (RuntimeException error) {
                    Log.w("CET", "Reading installed question bank", error);
                    importMessage = "题库无法打开，请重新导入";
                }
            } else {
                work.execute(() -> ArchiveImporter.delete(folder));
            }
        }
    }

    @Override protected void onSaveInstanceState(Bundle data) {
        super.onSaveInstanceState(data);
        Screen saved = screen.page() == Page.PRACTICE && practice != null
                ? Screen.practice(screen.attempt(), practice.index()) : screen;
        data.putBundle("screen", saved.save());
        ArrayList<Bundle> previous = new ArrayList<>();
        for (Screen item : history) previous.add(item.save());
        data.putParcelableArrayList("history", previous);
        data.putInt("year", year);
        data.putInt("track", track);
        data.putString("scope", scope);
        data.putInt("review", reviewTab);
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        rememberScroll();
        updatePalette();
        render();
    }

    @Override protected void onPause() {
        if (practice != null) practice.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        closePractice();
        if (transfer != null) transfer.cancel();
        work.shutdownNow();
        if (bank != null) bank.close();
        store.close();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (!history.isEmpty()) {
            change(history.removeLast());
        } else if (screen.page() != Page.HOME) {
            selectTab(Page.HOME);
        } else {
            super.onBackPressed();
        }
    }

    private void selectTab(Page page) {
        history.clear();
        change(Screen.page(page));
    }

    private void push(Screen screen) {
        if (this.screen.page() == Page.PRACTICE && practice != null) {
            history.addLast(Screen.practice(this.screen.attempt(), practice.index()));
        } else {
            history.addLast(this.screen);
        }
        change(screen);
    }

    private void change(Screen next) {
        rememberScroll();
        hideKeyboard();
        closePractice();
        screen = next;
        render();
    }

    private void rememberScroll() {
        if (scroll != null) scrollPositions.put(screen.page(), scroll.getScrollY());
    }

    void hideKeyboard() {
        View focused = getCurrentFocus();
        if (focused != null) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focused.getWindowToken(), 0);
            focused.clearFocus();
        }
    }

    private void closePractice() {
        if (practice != null) {
            practice.close();
            practice = null;
        }
    }

    private void updatePalette() {
        boolean systemDark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        int mode = preferences.getInt("theme", 0);
        ui = new StudyUi(this, mode == 2 || (mode == 0 && systemDark));
        getWindow().setStatusBarColor(ui.background);
        getWindow().setNavigationBarColor(ui.surface);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().setNavigationBarContrastEnforced(false);
            getWindow().setStatusBarContrastEnforced(false);
        }
        getWindow().getDecorView().setSystemUiVisibility(ui.dark ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    private void render() {
        root.removeAllViews();
        root.setBackgroundColor(ui.background);
        scroll = null;
        importStatus = null;
        importBar = null;
        switch (screen.page()) {
            case HOME -> home();
            case LIBRARY -> library();
            case REVIEW -> review();
            case SETTINGS -> settings();
            case PAPER -> paper();
            case PRACTICE, QUESTION -> practice();
            case RESULT -> result();
        }
    }

    private void header(String title, boolean back, boolean brand) {
        LinearLayout header = ui.row();
        int side = sidePadding();
        ui.pad(header, side, 7, side, 7);
        if (back) {
            header.addView(ui.iconButton(Symbol.BACK, "返回", this::onBackPressed));
            ui.gap(header, 12);
        } else if (brand) {
            View mark = ui.glyph(Symbol.BOOK, StudyUi.HERO_ACCENT, 25);
            mark.setBackground(ui.rounded(StudyUi.HERO, 13, 0));
            header.addView(mark, ui.dp(46), ui.dp(46));
            ui.gap(header, 12);
        }
        ui.weight(header, ui.title(title, 23));
        if (!back) header.addView(ui.iconButton(Symbol.SETTINGS, "设置", this::openSettings));
        ui.add(root, header);
    }

    private LinearLayout body(String title, boolean back, boolean brand, boolean tabs) {
        header(title, back, brand);
        LinearLayout body = ui.column();
        int side = sidePadding();
        ui.pad(body, side, 12, side, 24);
        scroll = ui.scroll(body);
        root.addView(scroll, new LinearLayout.LayoutParams(StudyUi.FILL, 0, 1));
        if (tabs) bottomNav();
        ScrollView view = scroll;
        int saved = scrollPositions.getOrDefault(screen.page(), 0);
        if (saved != 0) view.post(() -> view.scrollTo(0, saved));
        return body;
    }

    private int sidePadding() {
        return Math.max(20, (getResources().getConfiguration().screenWidthDp - 640) / 2);
    }

    private void bottomNav() {
        ui.separator(root);
        LinearLayout tabs = ui.row();
        tabs.setBackgroundColor(ui.surface);
        int sides = sidePadding();
        ui.pad(tabs, sides, 5, sides, 6);
        Page[] pages = {Page.HOME, Page.LIBRARY, Page.REVIEW};
        Symbol[] icons = {Symbol.HOME, Symbol.LIBRARY, Symbol.REVIEW};
        String[] labels = {"首页", "题库", "复习"};
        for (int i = 0; i < pages.length; i++) {
            Page tab = pages[i];
            boolean selected = screen.page() == tab;
            LinearLayout item = ui.column();
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setMinimumHeight(ui.dp(59));
            ui.pad(item, 4, 4, 4, 0);
            View glyph = ui.glyph(icons[i], selected ? ui.accent : ui.muted, 21);
            glyph.setBackground(ui.rounded(selected ? ui.tint : ui.surface, 13, 0));
            item.addView(glyph, ui.dp(57), ui.dp(29));
            TextView caption = ui.text(labels[i], 12, selected ? ui.accent : ui.muted, selected);
            caption.setGravity(Gravity.CENTER);
            ui.stacked(item, caption, 2);
            item.setContentDescription(labels[i]);
            item.setSelected(selected);
            ui.touch(item, ui.surface, 15, 0, () -> selectTab(tab));
            ui.weight(tabs, item);
        }
        ui.add(root, tabs);
    }

    private void examPicker(LinearLayout body) {
        ui.add(body, ui.segments(new String[]{"四级", "六级", "考研"}, exam.ordinal(), selected -> {
            exam = Exam.values()[selected];
            preferences.edit().putString("exam", exam.key).apply();
            year = 0;
            track = -1;
            scope = FULL;
            reviewLimit = 40;
            scrollPositions.clear();
            render();
        }));
    }

    private void home() {
        LinearLayout body = body("英语研习室", false, true, true);
        examPicker(body);
        if (bank == null) {
            installPanel(body);
            return;
        }
        List<Paper> papers = bank.papers(exam);
        if (papers.isEmpty()) {
            empty(body, "这个分类还没有试卷", "可以在设置里导入包含该分类的题库。", "题库管理", this::openSettings);
            return;
        }
        Attempt recent = null;
        for (Attempt attempt : store.attempts()) {
            Paper paper = bank.paper(attempt.paper);
            if (paper != null && paper.exam() == exam && !attempt.finished()) {
                recent = attempt;
                break;
            }
        }
        Paper paper = recent == null ? papers.get(0) : bank.paper(recent.paper);
        int total = recent == null ? paper.count(FULL) : size(paper, recent.scope);
        if (recent == null) {
            hero(body, "最新真题", paper.title(), exam.badge + "  ·  " + total + " 题",
                    "开始练习", () -> start(paper, FULL), -1, total);
        } else {
            Attempt saved = recent;
            hero(body, "继续练习", paper.title(), QuestionBank.sectionName(exam, saved.scope)
                            + "  ·  已答 " + saved.answered() + " / " + total + " 题",
                    "继续答题", () -> push(Screen.practice(saved.id, -1)), saved.answered(), total);
        }
        ui.stacked(body, ui.title("专项练习", 20), 23);
        if (exam != Exam.KAOYAN) {
            shortcut(body, Symbol.HEADPHONES, "听力", "分套练习与篇目跳转", () -> libraryScope("listening"), 10);
        }
        shortcut(body, Symbol.BOOK, "阅读", "从选词填空到阅读理解", () -> libraryScope(READING), 9);
        shortcut(body, Symbol.WRITE, "写作与翻译", "写下草稿，对照参考", () -> libraryScope(SUBJECTIVE), 9);
        ui.stacked(body, ui.button("查看全部 " + papers.size() + " 套真题", false, () -> libraryScope(FULL)), 14);
    }

    private void hero(LinearLayout body, String label, String title, String subtitle, String action,
                      Runnable click, int done, int total) {
        LinearLayout card = ui.column();
        card.setBackground(ui.rounded(StudyUi.HERO, 26, 0));
        ui.pad(card, 20, 19, 20, 18);
        LinearLayout top = ui.row();
        TextView caption = ui.text(label, 13, StudyUi.HERO_ACCENT, true);
        caption.setLetterSpacing(.04f);
        ui.weight(top, caption);
        View book = ui.glyph(Symbol.BOOK, StudyUi.HERO_ACCENT, 24);
        book.setBackground(ui.rounded(0xff2b5948, 15, 0));
        top.addView(book, ui.dp(41), ui.dp(41));
        ui.add(card, top);
        ui.stacked(card, ui.text(title, 27, StudyUi.HERO_INK, true), 4);
        TextView description = ui.text(subtitle, 14, StudyUi.HERO_MUTED, false);
        description.setLineSpacing(ui.dp(2), 1);
        ui.stacked(card, description, 6);
        if (done >= 0 && total > 0) {
            ui.spacer(card, 14);
            ui.meter(card, Math.min(done, total), total, 0xff3d6757, StudyUi.HERO_ACCENT);
        }
        ui.stacked(card, ui.button(action, StudyUi.HERO_ACCENT, StudyUi.HERO, 0, click), 16);
        ui.stacked(body, card, 14);
    }

    private void installPanel(LinearLayout body) {
        hero(body, "题库准备", "开始第一次练习", "四级 46 套 · 六级 76 套 · 考研 46 套\n下载或导入后，可离线作答。",
                transfer == null ? "下载题库 · 44 MiB" : "正在准备题库…",
                () -> beginImport(ArchiveImporter.Edition.TEXT, null), -1, 0);
        ui.stacked(body, ui.button("导入发布 ZIP 或 cet6.db", false, () -> pick(OPEN_BANK)), 10);
        ui.stacked(body, ui.button("下载附听力版 · 788 MiB", false, this::confirmAudioDownload), 8);
        showImportStatus(body);
    }

    private void libraryScope(String scope) {
        this.scope = scope;
        year = 0;
        track = -1;
        changeTabWithoutScroll(Page.LIBRARY);
    }

    private void changeTabWithoutScroll(Page page) {
        if (screen.page() == page) {
            scrollPositions.remove(page);
            render();
        } else {
            scrollPositions.remove(page);
            selectTab(page);
        }
    }

    private void library() {
        LinearLayout body = body("真题库", false, false, true);
        examPicker(body);
        if (bank == null) {
            installPanel(body);
            return;
        }
        List<Paper> all = bank.papers(exam);
        LinearLayout filters = ui.row();
        Set<Integer> years = new LinkedHashSet<>();
        for (Paper paper : all) years.add(paper.year());
        List<Integer> yearFilters = new ArrayList<>();
        yearFilters.add(0);
        yearFilters.addAll(years);
        ui.weight(filters, filter(year == 0 ? "全部年份" : year + " 年", "筛选年份", yearFilters, year,
                value -> value == 0 ? "全部年份" : value + " 年", value -> year = value));
        ui.gap(filters, 8);
        List<String> scopes = new ArrayList<>();
        for (String option : SCOPE_OPTIONS) if (exam != Exam.KAOYAN || !option.equals("listening")) scopes.add(option);
        ui.weight(filters, filter(scope.equals(FULL) ? "全部题型" : QuestionBank.sectionName(exam, scope), "筛选题型",
                scopes, scope, value -> value.equals(FULL) ? "全部题型" : QuestionBank.sectionName(exam, value), value -> scope = value));
        if (exam == Exam.KAOYAN) {
            ui.gap(filters, 8);
            ui.weight(filters, filter(trackName(track), "筛选卷别", java.util.Arrays.asList(-1, 1, 2, 0),
                    track, MainActivity::trackName, value -> track = value));
        }
        ui.stacked(body, filters, 12);
        List<Paper> matching = new ArrayList<>();
        for (Paper paper : all) {
            if ((year == 0 || year == paper.year()) && (track == -1 || paper.set() == track)
                    && paper.count(scope) > 0) matching.add(paper);
        }
        if (matching.isEmpty()) {
            empty(body, "没有符合条件的试卷", "", "清除筛选", () -> libraryScope(FULL));
            return;
        }
        Map<String, Attempt> attempts = store.latestByPaper();
        ui.stacked(body, ui.label("共 " + matching.size() + " 套试卷"), 14);
        int group = 0;
        for (Paper paper : matching) {
            if (paper.year() != group) {
                group = paper.year();
                ui.stacked(body, ui.title(group + " 年", 19), 14);
            }
            Attempt attempt = attempts.get(paper.key());
            String status = attempt == null ? "" : attempt.finished() ? "已交卷" : "练习中";
            String subtitle = paper.number() + "  ·  " + paper.count(scope) + " 题";
            if (scope.equals("listening") && bank.audio(paper) != null) subtitle += "  ·  有音频";
            shortcut(body, Symbol.BOOK, paper.exam() == Exam.KAOYAN ? paper.track() : paper.session(),
                    paper.exam() == Exam.KAOYAN ? paper.count(scope) + " 题" : subtitle, status, () -> {
                        if (scope.equals(FULL)) push(Screen.paper(paper.key()));
                        else start(paper, scope);
                    }, 8);
        }
    }

    private static String trackName(int value) {
        return switch (value) {
            case 1 -> "英语一";
            case 2 -> "英语二";
            case 0 -> "早年统考";
            default -> "全部卷别";
        };
    }

    private <T> Button filter(String label, String title, List<T> items, T selected,
                              Function<T, String> name, java.util.function.Consumer<T> choose) {
        return ui.button(label + " ▾", false, () -> ui.sheet(title, (dialog, options) -> {
            for (T value : items) {
                ui.stacked(options, ui.button(name.apply(value), value.equals(selected), () -> {
                    choose.accept(value);
                    dialog.dismiss();
                    scrollPositions.remove(screen.page());
                    render();
                }), 6);
            }
        }));
    }

    private void paper() {
        LinearLayout body = body("试卷详情", true, false, false);
        Paper paper = bank == null ? null : bank.paper(screen.key());
        if (paper == null) {
            empty(body, "找不到这套试卷", "请检查已导入的题库。", "返回", this::onBackPressed);
            return;
        }
        Attempt active = store.latest(paper.key(), FULL, true);
        hero(body, paper.exam().badge, paper.title(),
                paper.count(FULL) + " 题" + (bank.audio(paper) == null ? "" : "  ·  含听力音频"),
                active == null ? "开始整套练习" : "继续整套练习", () -> start(paper, FULL),
                active == null ? -1 : active.answered(), paper.count(FULL));
        Attempt last = store.latest(paper.key(), FULL, false);
        if (last != null && last.finished()) {
            ui.stacked(body, ui.button("查看上次结果", false, () -> push(Screen.result(last.id))), 10);
        }
        ui.stacked(body, ui.title("分题型练习", 20), 20);
        if (paper.exam() == Exam.KAOYAN && paper.year() <= 2004) {
            ui.stacked(body, ui.label("早年试卷部分题型未收录，题号沿用题库来源。"), 8);
        }
        for (Map.Entry<String, Integer> entry : paper.sections().entrySet()) {
            String section = entry.getKey();
            Attempt draft = store.latest(paper.key(), section, true);
            String count = draft == null ? entry.getValue() + " 题" : "已答 " + draft.answered() + " / " + entry.getValue();
            Symbol icon = "listening".equals(section) ? Symbol.HEADPHONES
                    : QuestionBank.inScope(section, SUBJECTIVE) ? Symbol.WRITE : Symbol.BOOK;
            shortcut(body, icon, QuestionBank.sectionName(paper.exam(), section), count, () -> start(paper, section), 9);
        }
    }

    void start(Paper paper, String scope) {
        List<Question> questions = bank.questions(paper, scope);
        if (questions.isEmpty()) {
            toast("这套试卷暂无该题型");
            return;
        }
        Attempt attempt = store.start(paper.key(), scope, questions.get(0).uid());
        push(Screen.practice(attempt.id, -1));
    }

    private int size(Paper paper, String scope) {
        return scope.startsWith(SINGLE) ? 1 : paper.count(scope);
    }

    private void review() {
        LinearLayout body = body("复习", false, false, true);
        examPicker(body);
        if (bank == null) {
            empty(body, "准备题库后开始复习", "", "准备题库", () -> selectTab(Page.HOME));
            return;
        }
        ui.stacked(body, ui.segments(REVIEW_TABS, reviewTab, selected -> {
            reviewTab = selected;
            reviewLimit = 40;
            scrollPositions.remove(Page.REVIEW);
            render();
        }), 12);
        int count = 0;
        boolean more = false;
        if (reviewTab == 4) {
            for (Attempt attempt : store.attempts()) {
                Paper paper = bank.paper(attempt.paper);
                if (paper == null || paper.exam() != exam) continue;
                if (count++ >= reviewLimit) { more = true; break; }
                String status = attempt.finished() ? "已交卷" : "继续";
                shortcut(body, Symbol.REVIEW, paper.title(), QuestionBank.sectionName(exam, attempt.scope)
                        + "  ·  " + date(attempt.updated), status, () -> push(attempt.finished()
                        ? Screen.result(attempt.id) : Screen.practice(attempt.id, -1)), 9);
            }
        } else if (reviewTab == 3) {
            for (StudyStore.Mark mark : store.marks(null)) {
                Question question = bank.question(mark.uid());
                Paper paper = question == null ? null : bank.paper(question.paperKey());
                if (paper == null || paper.exam() != exam) continue;
                if (count++ >= reviewLimit) { more = true; break; }
                shortcut(body, Symbol.BOOK, abbreviate(mark.snippet(), 76), paper.title(), () ->
                        ui.sheet("原文标记", (dialog, list) -> {
                            ui.add(list, ui.prose(mark.snippet(), readingSize(), true));
                            ui.stacked(list, ui.button("查看原文", true, () -> {
                                dialog.dismiss();
                                push(Screen.question(mark.uid(), true));
                            }), 12);
                            ui.stacked(list, ui.button("移除标记", false, () -> {
                                store.mark(mark, true);
                                dialog.dismiss();
                                rememberScroll();
                                render();
                            }), 8);
                        }), 9);
            }
        } else {
            for (StudyStore.Review item : store.reviews(reviewTab)) {
                Question question = bank.question(item.uid());
                Paper paper = question == null ? null : bank.paper(question.paperKey());
                if (paper == null || paper.exam() != exam) continue;
                if (count++ >= reviewLimit) { more = true; break; }
                String caption = paper.title() + "  ·  " + QuestionBank.sectionName(exam, question.section())
                        + "  ·  第 " + question.number() + " 题";
                String title = reviewTab == 2 ? item.note() : question.prompt();
                shortcut(body, reviewTab == 1 ? Symbol.STAR : Symbol.REVIEW, abbreviate(title, 88),
                        caption, () -> push(Screen.question(question.uid(), false)), 9);
            }
        }
        if (count == 0) {
            String[] messages = {"交卷后的错题会收在这里。", "点题目右上角的星星即可收藏。", "答题时点「笔记」记下思路。",
                    "长按材料文字，再点「标记」。", "开始练习后会自动保留进度。"};
            empty(body, "还没有" + REVIEW_TABS[reviewTab], messages[reviewTab], "去题库", () -> selectTab(Page.LIBRARY));
        } else if (more) {
            ui.stacked(body, ui.button("查看更多", false, () -> {
                rememberScroll();
                reviewLimit += 40;
                render();
            }), 12);
        }
    }

    private void practice() {
        if (bank == null) {
            empty(body("练习", true, false, false), "题库尚未准备", "", "返回", this::onBackPressed);
            return;
        }
        if (practice == null) {
            boolean standalone = screen.page() == Page.QUESTION;
            Attempt attempt = standalone ? null : store.attempt(screen.attempt());
            Question question = standalone ? bank.question(screen.key()) : null;
            Paper paper = standalone ? (question == null ? null : bank.paper(question.paperKey()))
                    : (attempt == null ? null : bank.paper(attempt.paper));
            List<Question> questions = paper == null ? java.util.Collections.emptyList()
                    : bank.questions(paper, standalone ? SINGLE + question.uid() : attempt.scope);
            if (questions.isEmpty()) {
                empty(body("练习", true, false, false), "这份练习的题目不在当前题库中", "", "返回", this::onBackPressed);
                return;
            }
            practice = new PracticeScreen(this, bank, store, paper, questions, attempt, screen.index());
            practice.render(ui, root);
            if (screen.showMaterial()) practice.showMaterial();
        } else {
            practice.render(ui, root);
        }
    }

    void submitted(long attempt) { change(Screen.result(attempt)); }

    private void result() {
        LinearLayout body = body("练习结果", true, false, false);
        Attempt attempt = store.attempt(screen.attempt());
        Paper paper = bank == null || attempt == null ? null : bank.paper(attempt.paper);
        if (paper == null) {
            empty(body, "这份练习的试卷不在当前题库中", "", "返回", this::onBackPressed);
            return;
        }
        List<Question> questions = bank.questions(paper, attempt.scope);
        StudyStore.Score score = StudyStore.score(attempt, questions);
        hero(body, paper.title(), "已完成练习", "已答 " + attempt.answered() + " / " + questions.size() + " 题  ·  "
                        + QuestionBank.sectionName(paper.exam(), attempt.scope),
                "逐题查看解析", () -> push(Screen.practice(attempt.id, 0)), -1, 0);
        LinearLayout counts = ui.panel(14);
        LinearLayout stats = ui.row();
        String[] values = {Integer.toString(score.correct()), Integer.toString(score.wrong()), Integer.toString(score.blank())};
        String[] labels = {"答对", "答错", "未作答"};
        for (int i = 0; i < values.length; i++) {
            LinearLayout column = ui.column();
            TextView value = ui.text(values[i], 26, i == 1 ? ui.danger : ui.ink, true);
            value.setGravity(Gravity.CENTER);
            ui.add(column, value);
            TextView label = ui.label(labels[i]);
            label.setGravity(Gravity.CENTER);
            ui.add(column, label);
            ui.weight(stats, column);
        }
        ui.add(counts, stats);
        if (score.correct() + score.wrong() > 0) {
            ui.stacked(counts, ui.label("客观题正确率 " + score.accuracy() + "%"), 12);
        }
        if (score.noKey() + score.subjective() > 0) {
            ui.stacked(counts, ui.label("未计分 · " + score.subjective() + " 道主观题、" + score.noKey() + " 道缺参考答案题"), 4);
        }
        ui.stacked(body, counts, 12);
        if (score.wrong() > 0) {
            ui.stacked(body, ui.title("错题", 19), 18);
            for (int i = 0; i < questions.size(); i++) {
                Question question = questions.get(i);
                String answer = attempt.answer(question.uid());
                if (question.subjective() || question.answer().isEmpty() || answer.isEmpty() || answer.equals(question.answer())) continue;
                int position = i;
                shortcut(body, Symbol.REVIEW, "第 " + question.number() + " 题 · " + QuestionBank.sectionName(paper.exam(), question.section()),
                        "作答 " + answer + "  ·  参考 " + question.answer(), () -> push(Screen.practice(attempt.id, position)), 8);
            }
        }
        ui.stacked(body, ui.button("再练一次", false, () -> start(paper, attempt.scope)), 16);
    }

    void openSettings() { push(Screen.page(Page.SETTINGS)); }

    private void settings() {
        LinearLayout body = body("设置", true, false, false);
        ui.add(body, ui.title("阅读偏好", 19));
        ui.stacked(body, ui.label("界面外观"), 10);
        ui.stacked(body, ui.segments(new String[]{"跟随系统", "浅色", "深色"}, preferences.getInt("theme", 0), selected -> {
            preferences.edit().putInt("theme", selected).apply();
            rememberScroll();
            updatePalette();
            render();
        }), 6);
        ui.stacked(body, ui.label("题目与材料字号"), 11);
        ui.stacked(body, ui.segments(new String[]{"标准", "大", "特大"}, preferences.getInt("reading-size", 0), selected -> {
            preferences.edit().putInt("reading-size", selected).apply();
            rememberScroll();
            render();
        }), 6);
        ui.stacked(body, ui.title("题库与音频", 19), 21);
        if (bank != null) {
            int papers = 0;
            for (Exam target : Exam.values()) papers += bank.papers(target).size();
            ui.stacked(body, ui.label("已安装 " + papers + " 套试卷 · " + bank.listeningFiles() + " 份听力音频"), 8);
        }
        ui.stacked(body, ui.button("导入 ZIP 或 cet6.db", true, () -> pick(OPEN_BANK)), 10);
        ui.stacked(body, ui.button("下载附听力版 · 788 MiB", false, this::confirmAudioDownload), 8);
        ui.stacked(body, ui.button("下载轻量题库 · 44 MiB", false, () -> beginImport(ArchiveImporter.Edition.TEXT, null)), 8);
        ui.stacked(body, ui.button("打开原版 v1.5.0 发布页", false, () -> openUrl(ArchiveImporter.RELEASE)), 8);
        showImportStatus(body);
        ui.stacked(body, ui.title("练习记录", 19), 22);
        ui.stacked(body, ui.button("导出 Android 备份", false, () -> pick(SAVE_BACKUP)), 8);
        ui.stacked(body, ui.button("导入 Android 备份", false, () -> pick(OPEN_BACKUP)), 8);
        ui.stacked(body, ui.label("记录保存在此设备，可用备份迁移到另一台 Android 设备。"), 8);
    }

    int readingSize() { return 18 + preferences.getInt("reading-size", 0) * 3; }

    private void confirmAudioDownload() {
        if (transfer != null) return;
        ui.sheet("下载附听力版", (dialog, body) -> {
            ui.add(body, ui.label("约 788 MiB。下载完成后可以离线播放，请确认网络和存储空间。"));
            ui.stacked(body, ui.button("确认下载", true, () -> {
                dialog.dismiss();
                beginImport(ArchiveImporter.Edition.AUDIO, null);
            }), 12);
        });
    }

    private void pick(int code) {
        if (transfer != null || backupBusy) {
            toast("请等当前文件操作完成");
            return;
        }
        Intent intent = new Intent(code == SAVE_BACKUP ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(code == OPEN_BANK ? "*/*" : "application/json");
        if (code == SAVE_BACKUP) intent.putExtra(Intent.EXTRA_TITLE, "CET-Android-backup.json");
        try {
            startActivityForResult(intent, code);
        } catch (ActivityNotFoundException error) {
            toast("设备上找不到可用的文件选择器");
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent intent) {
        super.onActivityResult(code, result, intent);
        if (result != RESULT_OK || intent == null || intent.getData() == null) return;
        if (code == OPEN_BANK) beginImport(null, intent.getData());
        else if (code == OPEN_BACKUP || code == SAVE_BACKUP) useBackup(code, intent.getData());
    }

    private void beginImport(ArchiveImporter.Edition edition, Uri uri) {
        if (transfer != null || backupBusy) return;
        transfer = new ArchiveImporter.Transfer();
        ArchiveImporter.Transfer task = transfer;
        importMessage = edition == null ? "正在导入题库…" : "正在从 GitHub 下载…";
        importPercent = edition == null ? -1 : 0;
        rememberScroll();
        render();
        work.execute(() -> {
            final int[] lastPercent = {-2};
            ArchiveImporter.Progress progress = (read, total) -> {
                int percent = total > 0 ? (int) (read * 100 / total) : -1;
                if (percent == lastPercent[0]) return;
                lastPercent[0] = percent;
                main.post(() -> {
                    if (transfer != task) return;
                    importPercent = percent;
                    importMessage = percent < 0 ? "正在解压题库…" : percent < 100
                            ? "正在下载  " + percent + "%" : "正在校验题库…";
                    updateImportViews();
                });
            };
            File folder = null;
            QuestionBank installed = null;
            String message = "";
            try {
                folder = edition == null
                        ? ArchiveImporter.importDocument(libraryRoot, getContentResolver(), uri, task, progress)
                        : ArchiveImporter.download(libraryRoot, edition, task, progress);
                installed = new QuestionBank(getApplicationContext(), folder);
                task.check();
            } catch (Exception error) {
                if (installed != null) installed.close();
                if (folder != null) ArchiveImporter.delete(folder);
                folder = null;
                installed = null;
                if (task.isCancelled()) message = "已取消导入";
                else {
                    Log.w("CET", "Installing question bank", error);
                    message = error.getMessage() != null && error.getMessage().matches("(?s).*[\\u4e00-\\u9fff].*")
                            ? error.getMessage() : "题库准备失败，请检查网络或文件后重试";
                }
            }
            File importedFolder = folder;
            QuestionBank importedBank = installed;
            String status = message;
            main.post(() -> finishImport(importedFolder, importedBank, status));
        });
    }

    private void finishImport(File folder, QuestionBank installed, String status) {
        boolean cancelled = transfer != null && transfer.isCancelled();
        transfer = null;
        if (isDestroyed() || cancelled || (folder != null && !preferences.edit().putString(LIBRARY, folder.getName()).commit())) {
            if (installed != null) installed.close();
            if (folder != null) ArchiveImporter.delete(folder);
            if (isDestroyed()) return;
            installed = null;
            status = cancelled ? "已取消导入" : "保存题库失败，请重试";
        }
        if (installed != null) {
            closePractice();
            if (bank != null) bank.close();
            File previous = bankDirectory;
            bank = installed;
            bankDirectory = folder;
            if (previous != null) work.execute(() -> ArchiveImporter.delete(previous));
            importMessage = "题库已准备，可以离线练习";
            toast(importMessage);
        } else {
            importMessage = status;
        }
        rememberScroll();
        render();
    }

    private void showImportStatus(LinearLayout body) {
        if (importMessage.isEmpty()) return;
        importStatus = ui.label(importMessage);
        importStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.stacked(body, importStatus, 10);
        if (transfer != null) {
            importBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            importBar.setMax(100);
            importBar.setProgressTintList(android.content.res.ColorStateList.valueOf(ui.accent));
            ui.stacked(body, importBar, 7);
            ui.stacked(body, ui.button("取消", false, () -> {
                if (transfer != null) transfer.cancel();
                importMessage = "正在取消…";
                updateImportViews();
            }), 6);
        }
        updateImportViews();
    }

    private void updateImportViews() {
        if (importStatus != null) importStatus.setText(importMessage);
        if (importBar != null) {
            importBar.setIndeterminate(importPercent < 0);
            if (importPercent >= 0) importBar.setProgress(importPercent);
        }
    }

    private void useBackup(int code, Uri uri) {
        if (backupBusy || transfer != null) return;
        backupBusy = true;
        work.execute(() -> {
            String message;
            try {
                if (code == SAVE_BACKUP) {
                    byte[] content = store.exportBackup().toString().getBytes(StandardCharsets.UTF_8);
                    try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                        if (output == null) throw new IOException("无法打开备份文件");
                        output.write(content);
                    }
                    message = "备份已导出";
                } else {
                    try (InputStream input = getContentResolver().openInputStream(uri);
                         ByteArrayOutputStream data = new ByteArrayOutputStream()) {
                        if (input == null) throw new IOException("无法读取备份文件");
                        byte[] buffer = new byte[8192];
                        int read;
                        while ((read = input.read(buffer)) != -1) {
                            if (data.size() + read > 32 * 1024 * 1024) throw new IOException("备份文件过大");
                            data.write(buffer, 0, read);
                        }
                        store.restoreBackup(new JSONObject(new String(data.toByteArray(), StandardCharsets.UTF_8)));
                    }
                    message = "备份已合并";
                }
            } catch (Exception error) {
                Log.w("CET", "Reading or writing practice backup", error);
                message = code == SAVE_BACKUP ? "无法导出备份" : "无法导入，请选择有效的 Android 版备份";
            }
            String status = message;
            main.post(() -> {
                backupBusy = false;
                if (!isDestroyed()) {
                    toast(status);
                    rememberScroll();
                    render();
                }
            });
        });
    }

    private void shortcut(LinearLayout parent, Symbol symbol, String title, String text, Runnable action, int top) {
        shortcut(parent, symbol, title, text, "", action, top);
    }

    private void shortcut(LinearLayout parent, Symbol symbol, String title, String text, String status,
                          Runnable action, int top) {
        LinearLayout row = ui.row();
        ui.touch(row, ui.surface, 17, ui.border, action);
        ui.pad(row, 12, 10, 10, 10);
        View icon = ui.glyph(symbol, ui.accent, 20);
        icon.setBackground(ui.rounded(ui.tint, 12, 0));
        row.addView(icon, ui.dp(40), ui.dp(40));
        ui.gap(row, 11);
        LinearLayout details = ui.column();
        ui.add(details, ui.text(title, 16, ui.ink, true));
        ui.stacked(details, ui.label(text), 1);
        ui.weight(row, details);
        if (!status.isEmpty()) {
            ui.gap(row, 6);
            row.addView(ui.badge(status, ui.accent, ui.tint));
        }
        row.addView(ui.glyph(Symbol.NEXT, ui.muted, 17), ui.dp(23), ui.dp(30));
        ui.stacked(parent, row, top);
    }

    private void empty(LinearLayout body, String title, String note, String action, Runnable callback) {
        LinearLayout panel = ui.panel(18);
        ui.add(panel, ui.title(title, 19));
        if (!note.isEmpty()) ui.stacked(panel, ui.label(note), 8);
        ui.stacked(panel, ui.button(action, true, callback), 14);
        ui.stacked(body, panel, 16);
    }

    void openUrl(String url) {
        Uri uri = Uri.parse(url);
        if (!"https".equals(uri.getScheme())) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (ActivityNotFoundException error) {
            toast("设备上找不到浏览器");
        }
    }

    void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    private static String date(long millis) {
        return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(millis));
    }

    private static String abbreviate(String text, int limit) {
        String singleLine = text.replaceAll("\\s+", " ").trim();
        return singleLine.length() <= limit ? singleLine : singleLine.substring(0, limit) + "…";
    }
}
