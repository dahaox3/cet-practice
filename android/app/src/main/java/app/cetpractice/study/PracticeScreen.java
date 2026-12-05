package app.cetpractice.study;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.SpannableString;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.cetpractice.study.QuestionBank.Material;
import app.cetpractice.study.QuestionBank.Option;
import app.cetpractice.study.QuestionBank.Paper;
import app.cetpractice.study.QuestionBank.Question;
import app.cetpractice.study.StudyStore.Attempt;
import app.cetpractice.study.StudyStore.Mark;
import app.cetpractice.study.StudyUi.Symbol;

final class PracticeScreen implements AutoCloseable {
    private static final int MARK = 119;
    private final MainActivity activity;
    private final QuestionBank bank;
    private final StudyStore store;
    private final Paper paper;
    private final List<Question> questions;
    private final Attempt attempt;
    private final List<Choice> choices = new ArrayList<>();
    private final Map<String, Integer> materialPositions = new HashMap<>();
    private int index;
    private StudyUi ui;
    private LinearLayout root;
    private Material material;
    private ReadingMaterial reading;
    private View favorite;
    private LinearLayout controls;
    private ListeningPlayer player;
    private Dialog materialSheet;
    private Dialog noteSheet;
    private EditText noteDraft;
    private boolean closed;

    private record Choice(LinearLayout view, TextView badge, Option option) {}

    PracticeScreen(MainActivity activity, QuestionBank bank, StudyStore store, Paper paper,
                   List<Question> questions, Attempt attempt, int startAt) {
        this.activity = activity;
        this.bank = bank;
        this.store = store;
        this.paper = paper;
        this.questions = questions;
        this.attempt = attempt;
        if (startAt >= 0) index = Math.min(startAt, questions.size() - 1);
        else if (attempt != null) {
            for (int i = 0; i < questions.size(); i++) {
                if (questions.get(i).uid().equals(attempt.current)) {
                    index = i;
                    break;
                }
            }
        }
    }

    int index() { return index; }
    private Question current() { return questions.get(index); }
    private boolean editable() { return attempt != null && !attempt.finished(); }
    private String answer() { return attempt == null ? "" : attempt.answer(current().uid()); }

    void render(StudyUi ui, LinearLayout root) {
        this.ui = ui;
        this.root = root;
        root.removeAllViews();
        choices.clear();
        Question question = current();
        material = bank.material(question);
        reading = ReadingMaterial.from(bank, question, material);
        header();
        LinearLayout content = ui.column();
        content.setFocusableInTouchMode(true);
        int side = Math.max(18, (activity.getResources().getConfiguration().screenWidthDp - 670) / 2);
        ui.pad(content, side, 12, side, 14);
        if ("listening".equals(question.section())) showListening(content);
        else if (player != null) player.pause();
        questionCard(content, question);
        if (!editable()) explanation(content, question);
        ScrollView scroll = ui.scroll(content);
        root.addView(scroll, new LinearLayout.LayoutParams(StudyUi.FILL, 0, 1));
        footer();
        content.requestFocus();
    }

    private void header() {
        LinearLayout header = ui.row();
        int side = Math.max(16, (activity.getResources().getConfiguration().screenWidthDp - 680) / 2);
        ui.pad(header, side, 6, side, 7);
        header.addView(ui.iconButton(Symbol.BACK, "返回", activity::onBackPressed));
        ui.gap(header, 10);
        LinearLayout labels = ui.column();
        ui.add(labels, ui.title(QuestionBank.sectionName(paper.exam(), current().section()), 18));
        String subtitle = attempt == null ? paper.title()
                : "练习进度 " + (index + 1) + " / " + questions.size() + "  ·  " + paper.exam().title;
        ui.add(labels, ui.label(subtitle));
        ui.weight(header, labels);
        favorite = ui.glyph(Symbol.STAR, ui.accent, 22);
        header.addView(favorite, ui.dp(48), ui.dp(48));
        updateFavorite();
        ui.add(root, header);
        if (attempt != null) ui.meter(root, index + 1, questions.size(), ui.border, ui.accent);
        else ui.separator(root);
    }

    private void updateFavorite() {
        Question question = current();
        boolean saved = store.review(question.uid()).favorite();
        favorite.setSelected(saved);
        favorite.setContentDescription(saved ? "取消收藏" : "收藏本题");
        ui.touch(favorite, saved ? ui.tint : ui.surface, 14, saved ? ui.accent : ui.border, () -> {
            store.favorite(question.uid(), !saved);
            updateFavorite();
            activity.toast(saved ? "已取消收藏" : "已收藏");
        });
    }

    private void showListening(LinearLayout content) {
        LinearLayout audio = ui.panel(12);
        File file = bank.audio(paper);
        if (file == null) {
            ui.add(audio, ui.label(paper.audio().isEmpty() ? "原版题库未收录本套音频" : "当前题库未安装听力音频"));
            if (!paper.audio().isEmpty()) {
                ui.stacked(audio, ui.button("获取听力音频", false, activity::openSettings), 6);
            }
        } else {
            if (player == null) {
                player = new ListeningPlayer(activity, file, bank.cues(paper), attempt == null ? 0 : attempt.audioMs,
                        position -> {
                            if (attempt != null) store.saveAudio(attempt, position);
                        });
            }
            player.attach(ui, audio);
        }
        ui.add(content, audio);
        ui.spacer(content, 10);
    }

    private void questionCard(LinearLayout parent, Question question) {
        LinearLayout panel = ui.panel(15);
        LinearLayout heading = ui.row();
        heading.addView(ui.badge("第 " + question.number() + " 题", ui.accent, ui.tint));
        if (question.subjective() || !editable()) {
            ui.gap(heading, 8);
            String label = question.subjective() ? "主观题" : outcome(question);
            boolean wrong = "答错".equals(label);
            heading.addView(ui.badge(label, wrong ? ui.danger : ui.muted, wrong ? ui.dangerTint : ui.background));
        }
        ui.add(panel, heading);
        String prompt = question.prompt().replaceAll("__\\((\\d+)\\)__", "〔$1〕");
        TextView stem = ui.prose(prompt, activity.readingSize(), !ReadingMaterial.mostlyChinese(prompt));
        ui.stacked(panel, stem, 10);
        if (material != null && question.subjective()) showImages(panel);
        if (question.subjective()) {
            if (editable()) {
                EditText input = ui.field("在这里写下你的作答", answer());
                input.setMinLines(5);
                input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
                input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(16_000)});
                Question capturing = question;
                input.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
                    @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                        store.save(attempt, capturing.uid(), value.toString());
                    }
                    @Override public void afterTextChanged(Editable value) {}
                });
                ui.stacked(panel, input, 14);
            } else if (!answer().isEmpty()) {
                ui.stacked(panel, ui.label("你的作答"), 14);
                ui.stacked(panel, ui.prose(answer(), activity.readingSize(), !ReadingMaterial.mostlyChinese(answer())), 3);
            }
        } else {
            List<Option> options = bank.options(question, material);
            if (options.isEmpty()) {
                ui.stacked(panel, ui.label("题库未收录可选答案。"), 12);
            } else {
                choices(panel, options, question);
            }
        }
        ui.add(parent, panel);
    }

    private void choices(LinearLayout parent, List<Option> options, Question question) {
        boolean paragraphOrder = material != null && material.content().optJSONArray("ordering_paragraphs") != null
                && material.content().optJSONArray("ordering_paragraphs").length() > 0;
        boolean twoColumns = options.size() > 6 && (paragraphOrder || options.stream().allMatch(option -> option.text().length() <= 24));
        LinearLayout row = null;
        for (int i = 0; i < options.size(); i++) {
            Option option = options.get(i);
            if (twoColumns && i % 2 == 0) {
                row = ui.row();
                row.setGravity(Gravity.TOP);
                ui.stacked(parent, row, 8);
            }
            LinearLayout view = ui.row();
            view.setMinimumHeight(ui.dp(twoColumns ? 51 : 58));
            ui.pad(view, 10, 8, 9, 8);
            TextView letter = ui.badge(option.key(), ui.accent, ui.tint);
            letter.setTextSize(14);
            letter.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            view.addView(letter, ui.dp(29), ui.dp(29));
            ui.gap(view, 9);
            String text = paragraphOrder ? option.key() + " 段" : option.text();
            if (text.equals(option.key() + " 段")) text = "段落";
            if (!text.isEmpty()) {
                TextView optionText = ui.text(text, Math.max(14, activity.readingSize() - 2), ui.ink, false);
                optionText.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                ui.weight(view, optionText);
            }
            view.setContentDescription(option.key() + (text.isEmpty() ? "" : "，" + text));
            if (editable()) {
                view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo node) {
                        super.onInitializeAccessibilityNodeInfo(host, node);
                        node.setClassName("android.widget.RadioButton");
                        node.setCheckable(true);
                        node.setChecked(host.isSelected());
                    }
                });
                view.setOnClickListener(clicked -> {
                    store.save(attempt, question.uid(), option.key());
                    updateChoices();
                });
            }
            choices.add(new Choice(view, letter, option));
            if (twoColumns) {
                if (i % 2 == 1) ui.gap(row, 8);
                ui.weight(row, view);
                if (i == options.size() - 1 && i % 2 == 0) {
                    ui.gap(row, 8);
                    ui.weight(row, new View(activity));
                }
            } else {
                ui.stacked(parent, view, 8);
            }
        }
        updateChoices();
    }

    private void updateChoices() {
        for (Choice choice : choices) {
            boolean picked = choice.option().key().equals(answer());
            boolean keyed = !editable() && choice.option().key().equals(current().answer());
            boolean wrong = !editable() && picked && !keyed && !current().answer().isEmpty();
            int box = wrong ? ui.dangerTint : picked || keyed ? ui.tint : ui.surface;
            int stroke = wrong ? ui.danger : picked || keyed ? ui.accent : ui.border;
            if (editable()) ui.touch(choice.view(), box, 13, stroke, null);
            else choice.view().setBackground(ui.rounded(box, 13, stroke));
            choice.view().setSelected(picked);
            choice.badge().setBackground(ui.rounded(wrong ? ui.danger : picked || keyed ? ui.accent : ui.tint, 8, 0));
            choice.badge().setTextColor(picked || keyed ? ui.background : ui.accent);
            if (Build.VERSION.SDK_INT >= 30) {
                choice.view().setStateDescription(keyed ? "参考答案" : wrong ? "你的答案，答错" : picked ? "已选择" : null);
            }
        }
    }

    private String outcome(Question question) {
        if (question.answer().isEmpty()) return "无参考答案";
        if (attempt == null) return "解析";
        if (answer().isEmpty()) return "未作答";
        return question.answer().equals(answer()) ? "答对" : "答错";
    }

    private void explanation(LinearLayout body, Question question) {
        LinearLayout panel = ui.panel(15);
        ui.add(panel, ui.title(question.subjective() ? "参考作答" : "参考答案与解析", 19));
        if (!question.subjective()) {
            String display = question.answer().isEmpty() ? "这道题还没有参考答案" : "参考答案  " + question.answer();
            ui.stacked(panel, ui.text(display, 16, ui.accent, true), 8);
        }
        String reference = question.subjective() ? question.answer() : "";
        if (question.subjective() && material != null && reference.isEmpty()) {
            reference = material.content().optString("essay".equals(question.type()) ? "model_essay" : "reference_translation");
        }
        if (!reference.isEmpty()) {
            ui.stacked(panel, ui.prose(reference, activity.readingSize(), !ReadingMaterial.mostlyChinese(reference)), 8);
        }
        String analysis = question.analysis();
        if (analysis.isEmpty() && material != null && question.subjective()) analysis = material.analysis();
        if (analysis.isEmpty() && reference.isEmpty()) ui.stacked(panel, ui.label("题库暂未提供详细解析。"), 8);
        else if (!analysis.isEmpty() && !analysis.equals(reference)) {
            ui.stacked(panel, ui.prose(analysis, activity.readingSize() - 2, !ReadingMaterial.mostlyChinese(analysis)), 9);
        }
        if (paper.exam() == QuestionBank.Exam.KAOYAN && !question.subjective()) {
            String evidence = bank.answerCheck(question);
            if (!evidence.isEmpty()) ui.stacked(panel, ui.label(evidence), 10);
        }
        if ("needs_review".equals(question.status())) {
            ui.stacked(panel, ui.label("原题库将此题标记为待复核。"), 8);
        }
        if (question.source().startsWith("https://")) {
            ui.stacked(panel, ui.button("查看题目来源", false, () -> activity.openUrl(question.source())), 12);
        }
        ui.stacked(body, panel, 10);
    }

    private void showImages(LinearLayout parent) {
        JSONArray images = material.content().optJSONArray("source_images");
        if (images == null) return;
        for (int i = 0; i < images.length(); i++) {
            JSONObject info = images.optJSONObject(i);
            if (info == null) continue;
            JSONObject download = info.optJSONObject("download");
            File file = download == null ? null : bank.image(download.optString("file"));
            if (file != null) {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getPath(), options);
                options.inSampleSize = 1;
                while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1800) options.inSampleSize *= 2;
                options.inJustDecodeBounds = false;
                Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
                if (bitmap != null) {
                    ImageView image = new ImageView(activity);
                    image.setAdjustViewBounds(true);
                    image.setImageBitmap(bitmap);
                    image.setContentDescription("题目附图 " + (i + 1));
                    ui.stacked(parent, image, 10);
                    continue;
                }
            }
            String url = info.optString("url");
            if (url.startsWith("https://")) {
                ui.stacked(parent, ui.button("打开题目附图", false, () -> activity.openUrl(url)), 9);
            }
        }
    }

    private void footer() {
        ui.separator(root);
        controls = ui.column();
        controls.setBackgroundColor(ui.surface);
        int side = Math.max(14, (activity.getResources().getConfiguration().screenWidthDp - 670) / 2);
        ui.pad(controls, side, 6, side, 7);
        LinearLayout tools = ui.row();
        if (!reading.original().isEmpty()) {
            ui.weight(tools, ui.button(reading.listening() ? "听力原文" : "阅读材料", false, this::showMaterial));
            ui.gap(tools, 7);
        }
        String noteLabel = store.review(current().uid()).note().isEmpty() ? "笔记" : "已有笔记";
        ui.weight(tools, ui.button(noteLabel, false, this::showNote));
        if (attempt != null) {
            ui.gap(tools, 7);
            ui.weight(tools, ui.button("题卡", false, this::showAnswerSheet));
        }
        ui.add(controls, tools);
        LinearLayout move = ui.row();
        if (attempt == null) {
            ui.weight(move, ui.button("重练这题", true, () -> activity.start(paper, QuestionBank.SINGLE + current().uid())));
        } else {
            Button previous = ui.button("上一题", false, () -> go(index - 1));
            if (index == 0) {
                previous.setEnabled(false);
                previous.setAlpha(.45f);
            }
            ui.weight(move, previous);
            ui.gap(move, 9);
            boolean last = index + 1 == questions.size();
            ui.weight(move, ui.button(last ? editable() ? "交卷" : "回到结果" : "下一题", true, () -> {
                if (!last) go(index + 1);
                else if (editable()) confirmSubmit();
                else activity.onBackPressed();
            }));
        }
        ui.stacked(controls, move, 7);
        ui.add(root, controls);
        root.requestApplyInsets();
    }

    void keyboardVisible(boolean visible) {
        if (controls != null) controls.setVisibility(visible ? View.GONE : View.VISIBLE);
    }

    private void go(int target) {
        if (target < 0 || target >= questions.size() || target == index) return;
        activity.hideKeyboard();
        index = target;
        if (editable()) store.save(attempt, current().uid(), null);
        render(ui, root);
    }

    private void showAnswerSheet() {
        ui.sheet("题卡", (dialog, body) -> {
            if (editable()) {
                LinearLayout summary = ui.row();
                ui.weight(summary, ui.label("已答 " + attempt.answered() + " / " + questions.size() + " 题"));
                summary.addView(ui.button("交卷", true, () -> {
                    dialog.dismiss();
                    confirmSubmit();
                }), ui.dp(88), StudyUi.WRAP);
                ui.add(body, summary);
            } else {
                ui.add(body, ui.label("点题号查看作答与解析"));
            }
            String section = "";
            LinearLayout row = null;
            final int columns = 5;
            int used = 0;
            for (int i = 0; i < questions.size(); i++) {
                Question question = questions.get(i);
                if (!question.section().equals(section)) {
                    fillRow(row, columns - used);
                    section = question.section();
                    ui.stacked(body, ui.title(QuestionBank.sectionName(paper.exam(), section), 15), 12);
                    row = null;
                    used = 0;
                }
                if (row == null || used == columns) {
                    row = ui.row();
                    ui.stacked(body, row, 6);
                    used = 0;
                }
                String answer = attempt.answer(question.uid());
                boolean wrong = !editable() && !question.subjective() && !answer.isEmpty()
                        && !question.answer().isEmpty() && !answer.equals(question.answer());
                int fill = wrong ? ui.dangerTint : answer.isEmpty() ? ui.surface : ui.tint;
                int text = wrong ? ui.danger : answer.isEmpty() ? ui.muted : ui.accent;
                int target = i;
                Button key = ui.button(Integer.toString(question.number()), fill, text, i == index ? ui.accent : ui.border, () -> {
                    dialog.dismiss();
                    go(target);
                });
                key.setContentDescription("第 " + question.number() + " 题，" + (wrong ? "答错" : answer.isEmpty() ? "未答" : "已答"));
                key.setSelected(i == index);
                if (used++ > 0) ui.gap(row, 6);
                ui.weight(row, key);
            }
            fillRow(row, columns - used);
        });
    }

    private void fillRow(LinearLayout row, int rest) {
        if (row == null) return;
        while (rest-- > 0) {
            ui.gap(row, 6);
            ui.weight(row, new View(activity));
        }
    }

    private void confirmSubmit() {
        ui.sheet("交卷确认", (dialog, body) -> {
            int answered = 0;
            for (Question question : questions) if (!attempt.answer(question.uid()).isEmpty()) answered++;
            int remaining = questions.size() - answered;
            ui.add(body, ui.label(remaining == 0 ? "所有题目均已作答，可以查看结果。" : "还有 " + remaining + " 题未作答。"));
            ui.stacked(body, ui.button("确认交卷", true, () -> {
                if (player != null) player.pause();
                store.submit(attempt, questions);
                dialog.dismiss();
                activity.submitted(attempt.id);
            }), 14);
            ui.stacked(body, ui.button("继续答题", false, dialog::dismiss), 7);
        });
    }

    private void showNote() {
        Question question = current();
        noteSheet = ui.sheet("笔记", (dialog, body) -> {
            noteDraft = ui.field("记录解题思路或生词", store.review(question.uid()).note());
            noteDraft.setMinLines(4);
            noteDraft.setFilters(new InputFilter[]{new InputFilter.LengthFilter(12_000)});
            ui.add(body, noteDraft);
            ui.stacked(body, ui.button("保存笔记", true, () -> {
                dialog.dismiss();
                activity.toast("笔记已保存");
            }), 10);
        });
        noteSheet.setOnDismissListener(dialog -> {
            saveNote(question.uid());
            noteDraft = null;
            noteSheet = null;
            if (!closed && !activity.isFinishing() && !activity.isDestroyed()) render(ui, root);
        });
    }

    private void saveNote(String uid) {
        if (noteDraft == null) return;
        String note = noteDraft.getText().toString().trim();
        if (!note.equals(store.review(uid).note())) store.note(uid, note);
    }

    void showMaterial() {
        if (reading == null || reading.original().isEmpty()) return;
        String title = reading.listening() ? "听力原文" : "阅读材料";
        String passage = current().paperKey() + ":" + current().section() + ":" + current().group();
        materialSheet = ui.sheet(title, (dialog, body) -> {
            LinearLayout section = ui.column();
            ui.add(body, section);
            displayMaterial(section, passage, 0);
            View parent = (View) body.getParent();
            parent.post(() -> parent.scrollTo(0, materialPositions.getOrDefault(passage, 0)));
            dialog.setOnDismissListener(dismiss -> {
                materialPositions.put(passage, parent.getScrollY());
                materialSheet = null;
            });
        });
    }

    private void displayMaterial(LinearLayout section, String passage, int language) {
        section.removeAllViews();
        if (!reading.translation().isEmpty()) {
            ui.add(section, ui.segments(new String[]{"原文", "译文"}, language,
                    selected -> displayMaterial(section, passage, selected)));
        }
        String raw = language == 0 ? reading.original() : reading.translation();
        TextView text = ui.prose(language == 0 ? highlighted(raw, passage) : raw, activity.readingSize(),
                language == 0 && !ReadingMaterial.mostlyChinese(raw));
        if (language == 0) {
            text.setCustomSelectionActionModeCallback(new ActionMode.Callback() {
                @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                    menu.add(Menu.NONE, MARK, Menu.NONE, "标记").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
                    return true;
                }
                @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) { return false; }
                @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                    if (item.getItemId() != MARK) return false;
                    int start = Math.min(text.getSelectionStart(), text.getSelectionEnd());
                    int end = Math.max(text.getSelectionStart(), text.getSelectionEnd());
                    if (start >= 0 && end > start && end <= raw.length()) {
                        String snippet = raw.substring(start, end).trim();
                        if (!snippet.isEmpty() && snippet.length() <= 1500) {
                            store.mark(new Mark(current().uid(), passage, snippet), false);
                            mode.finish();
                            text.setText(highlighted(raw, passage));
                            activity.toast("原文已标记");
                        }
                    }
                    return true;
                }
                @Override public void onDestroyActionMode(ActionMode mode) {}
            });
        }
        ui.stacked(section, text, 8);
    }

    private CharSequence highlighted(String raw, String passage) {
        SpannableString text = new SpannableString(raw);
        for (Mark mark : store.marks(passage)) {
            if (mark.snippet().isEmpty()) continue;
            int found = raw.indexOf(mark.snippet());
            while (found >= 0) {
                int end = found + mark.snippet().length();
                text.setSpan(new BackgroundColorSpan(ui.highlight), found, end, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE);
                found = raw.indexOf(mark.snippet(), end);
            }
        }
        return text;
    }

    void pause() {
        if (player != null) player.pause();
        saveNote(current().uid());
    }

    @Override public void close() {
        closed = true;
        saveNote(current().uid());
        if (materialSheet != null) materialSheet.dismiss();
        if (noteSheet != null) noteSheet.dismiss();
        if (player != null) player.close();
    }
}
