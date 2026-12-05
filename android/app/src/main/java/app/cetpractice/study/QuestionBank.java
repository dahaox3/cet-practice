package app.cetpractice.study;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class QuestionBank implements AutoCloseable {
    enum Exam {
        CET4("cet4", "四级", "CET-4"),
        CET6("cet6", "六级", "CET-6"),
        KAOYAN("kaoyan", "考研", "考研英语");

        final String key;
        final String title;
        final String badge;

        Exam(String key, String title, String badge) {
            this.key = key;
            this.title = title;
            this.badge = badge;
        }

        static Exam from(String key) {
            for (Exam exam : values()) if (exam.key.equals(key)) return exam;
            return CET4;
        }
    }

    static final String FULL = "full";
    static final String SINGLE = "question:";
    static final String READING = "reading";
    static final String SUBJECTIVE = "subjective";
    private static final String QUESTION_ORDER = "CASE section WHEN 'listening' THEN 0 WHEN 'cloze' THEN 1 "
            + "WHEN 'matching' THEN 2 WHEN 'reading1' THEN 3 WHEN 'reading2' THEN 4 "
            + "WHEN 'writing' THEN 5 WHEN 'translation' THEN 6 ELSE 7 END";
    private static final String QUESTION_FIELDS = "uid,paper_key,section,group_key,q_no,qtype,stem,"
            + "options_json,answer,analysis_text,source_file,status";
    private static final Pattern READING_INSTRUCTIONS = Pattern.compile(
            "Questions\\s+\\d+\\s+(?:to|and)\\s+\\d+\\s+are\\s+based\\s+on\\s+the\\s+following\\s+passage\\.?",
            Pattern.CASE_INSENSITIVE);

    record Paper(int id, String key, Exam exam, int year, int month, int set, String audio,
                 Map<String, Integer> sections) {
        String session() { return year + " 年 " + month + " 月"; }
        String track() { return set == 1 ? "英语一" : set == 2 ? "英语二" : "早年统考"; }
        String number() { return exam == Exam.KAOYAN ? track() : "第 " + set + " 套"; }
        String title() { return (exam == Exam.KAOYAN ? year + " 年" : session()) + " · " + number(); }

        int count(String scope) {
            int count = 0;
            for (Map.Entry<String, Integer> item : sections.entrySet()) {
                if (inScope(item.getKey(), scope)) count += item.getValue();
            }
            return count;
        }
    }

    record Question(String uid, String paperKey, String section, String group, int number, String type, String stem,
                    JSONArray options, String answer, String analysis, String source, String status) {
        boolean subjective() { return "essay".equals(type) || "translation".equals(type); }
        String prompt() {
            if (!stem.trim().isEmpty()) return stem;
            return switch (section) {
                case "listening" -> "听录音，选择答案";
                case "matching" -> "选择对应的段落或选项";
                default -> "选择适合第 " + number + " 题的选项";
            };
        }
    }

    record Material(String group, String directions, JSONObject content, JSONObject translation, String analysis) {}
    record Option(String key, String text) {}

    private final SQLiteDatabase db;
    private final File directory;
    private final Map<String, Paper> papers = new LinkedHashMap<>();
    private final Map<String, JSONObject> supportingAssets = new LinkedHashMap<>();
    private final Context context;

    QuestionBank(Context context, File directory) {
        this.context = context;
        this.directory = directory;
        db = open(new File(directory, "bank.db"));
        try {
            Map<Integer, Map<String, Integer>> counts = new LinkedHashMap<>();
            try (Cursor rows = db.rawQuery("SELECT paper_id,section,COUNT(*) FROM questions GROUP BY paper_id,section "
                    + "ORDER BY " + QUESTION_ORDER, null)) {
                while (rows.moveToNext()) {
                    counts.computeIfAbsent(rows.getInt(0), id -> new LinkedHashMap<>())
                            .put(rows.getString(1), rows.getInt(2));
                }
            }
            try (Cursor rows = db.rawQuery("SELECT id,paper_key,exam_type,year,month,set_no,audio_path FROM papers "
                    + "ORDER BY year DESC,month DESC,set_no", null)) {
                while (rows.moveToNext()) {
                    int id = rows.getInt(0);
                    if (!counts.containsKey(id)) continue;
                    Paper paper = new Paper(id, get(rows, 1), Exam.from(get(rows, 2)), rows.getInt(3),
                            rows.getInt(4), rows.getInt(5), get(rows, 6), counts.get(id));
                    papers.put(paper.key(), paper);
                }
            }
        } catch (RuntimeException error) {
            db.close();
            throw error;
        }
    }

    static void validate(File file) throws IOException {
        try (SQLiteDatabase database = open(file)) {
            try (Cursor check = database.rawQuery("PRAGMA quick_check(1)", null)) {
                if (!check.moveToFirst() || !"ok".equals(check.getString(0))) {
                    throw new IOException("SQLite 题库已损坏");
                }
            }
            try (Cursor rows = database.rawQuery("SELECT p.paper_key,p.exam_type,p.year,p.month,p.set_no,p.audio_path,"
                    + QUESTION_FIELDS.replace("paper_key", "q.paper_key")
                    + " FROM papers p JOIN questions q ON p.id=q.paper_id LIMIT 1", null)) {
                if (!rows.moveToFirst()) throw new IOException("这份题库没有试题");
            }
            try (Cursor schema = database.rawQuery("SELECT paper_id,section,group_key,directions,content_json,"
                    + "translation_json,analysis_text FROM section_materials LIMIT 0", null)) {
                schema.getColumnCount();
            }
        } catch (SQLiteException error) {
            throw new IOException("无法读取题库，请使用原版 v1.5.0 发布包或其中的 cet6.db", error);
        }
    }

    private static SQLiteDatabase open(File file) {
        return SQLiteDatabase.openDatabase(file.getAbsolutePath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
    }

    Paper paper(String key) { return papers.get(key); }

    List<Paper> papers(Exam exam) {
        List<Paper> result = new ArrayList<>();
        for (Paper paper : papers.values()) if (paper.exam() == exam) result.add(paper);
        return result;
    }

    List<Question> questions(Paper paper, String scope) {
        List<Question> result = new ArrayList<>();
        if (scope.startsWith(SINGLE)) {
            Question question = question(scope.substring(SINGLE.length()));
            if (question != null && question.paperKey().equals(paper.key())) result.add(question);
            return result;
        }
        String order = paper.exam() == Exam.KAOYAN ? "q_no,q_index" : QUESTION_ORDER + ",q_index";
        try (Cursor rows = db.rawQuery("SELECT " + QUESTION_FIELDS + " FROM questions WHERE paper_id=? ORDER BY " + order,
                new String[]{Integer.toString(paper.id())})) {
            while (rows.moveToNext()) {
                if (inScope(get(rows, 2), scope)) result.add(readQuestion(rows));
            }
        }
        return result;
    }

    Question question(String uid) {
        try (Cursor rows = db.rawQuery("SELECT " + QUESTION_FIELDS + " FROM questions WHERE uid=?", new String[]{uid})) {
            return rows.moveToFirst() ? readQuestion(rows) : null;
        }
    }

    private static Question readQuestion(Cursor row) {
        return new Question(get(row, 0), get(row, 1), get(row, 2), get(row, 3), row.getInt(4), get(row, 5),
                get(row, 6), array(get(row, 7)), get(row, 8), get(row, 9), get(row, 10), get(row, 11));
    }

    Material material(Question question) {
        try (Cursor row = db.rawQuery("SELECT group_key,directions,content_json,translation_json,analysis_text "
                + "FROM section_materials WHERE paper_id=(SELECT id FROM papers WHERE paper_key=?) AND section=? "
                + "ORDER BY CASE WHEN group_key=? THEN 0 ELSE 1 END,group_key LIMIT 1",
                new String[]{question.paperKey(), question.section(), question.group()})) {
            if (!row.moveToFirst()) return null;
            return new Material(get(row, 0), get(row, 1), object(get(row, 2)), object(get(row, 3)), get(row, 4));
        }
    }

    List<Option> options(Question question, Material material) {
        List<Option> result = new ArrayList<>();
        for (int i = 0; i < question.options().length(); i++) {
            JSONObject item = question.options().optJSONObject(i);
            if (item == null || item.optString("key").isEmpty()) continue;
            result.add(new Option(item.optString("key"), item.optString("text")));
        }
        if (!result.isEmpty() || material == null || !"match".equals(question.type())) return result;
        JSONArray paragraphs = material.content().optJSONArray("paragraphs");
        if (paragraphs == null) return result;
        for (int i = 0; i < paragraphs.length(); i++) {
            JSONObject item = paragraphs.optJSONObject(i);
            if (item == null || item.optString("label").isEmpty()) continue;
            String label = item.optString("label");
            result.add(new Option(label, label + " 段"));
        }
        return result;
    }

    int listeningFiles() {
        return countFiles(new File(directory, "resources"), "(?i).+\\.(m4a|mp3|aac|wav)");
    }

    private static int countFiles(File directory, String pattern) {
        int count = 0;
        File[] children = directory.listFiles();
        if (children != null) {
            for (File child : children) {
                count += child.isDirectory() ? countFiles(child, pattern) : child.getName().matches(pattern) ? 1 : 0;
            }
        }
        return count;
    }

    File audio(Paper paper) {
        return paper.audio().isEmpty() ? null : assetFile("resources", paper.audio());
    }

    File image(String location) {
        String filename = new File(location).getName();
        if (!filename.matches("[a-f0-9]{64}\\.(jpg|jpeg|png|webp)")) return null;
        return assetFile("kaoyan-assets", filename);
    }

    private File assetFile(String subdirectory, String name) {
        File root = new File(directory, subdirectory);
        try {
            File file = new File(root, name).getCanonicalFile();
            return file.toPath().startsWith(root.getCanonicalFile().toPath()) && file.isFile() ? file : null;
        } catch (IOException error) {
            return null;
        }
    }

    JSONArray cues(Paper paper) {
        String name = paper.exam() == Exam.CET4 ? "cet4ListeningCues.json" : "cet6ListeningCues.json";
        JSONObject cues = asset(name).optJSONObject(paper.key());
        if (cues == null) return new JSONArray();
        JSONArray items = cues.optJSONArray("cues");
        return items == null ? new JSONArray() : items;
    }

    String formattedPassage(Question question, String text) {
        JSONArray cuts = asset("readingParagraphs.json").optJSONArray(question.paperKey() + ":" + question.section());
        if (cuts == null || text.isEmpty()) return text;
        List<String> paragraphs = new ArrayList<>();
        int from = 0;
        for (int i = 0; i <= cuts.length(); i++) {
            int to = i == cuts.length() ? text.length() : cuts.optInt(i);
            if (to <= from || to > text.length()) continue;
            String paragraph = READING_INSTRUCTIONS.matcher(text.substring(from, to)).replaceAll(" ").trim();
            if (!paragraph.isEmpty()) paragraphs.add(paragraph);
            from = to;
        }
        return String.join("\n\n", paragraphs);
    }

    String answerCheck(Question question) {
        try (Cursor row = db.rawQuery("SELECT summary FROM answer_checks WHERE uid=? AND answer=?",
                new String[]{question.uid(), question.answer()})) {
            return row.moveToFirst() ? get(row, 0) : "";
        } catch (SQLiteException olderBank) {
            return "";
        }
    }

    private JSONObject asset(String name) {
        JSONObject asset = supportingAssets.get(name);
        if (asset != null) return asset;
        try (InputStream input = context.getAssets().open(name); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n);
            asset = object(new String(output.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException error) {
            asset = new JSONObject();
        }
        supportingAssets.put(name, asset);
        return asset;
    }

    static boolean inScope(String section, String scope) {
        return switch (scope) {
            case FULL -> true;
            case READING -> section.startsWith("reading") || section.equals("matching") || section.equals("cloze");
            case SUBJECTIVE -> section.equals("writing") || section.equals("translation");
            default -> scope.equals(section);
        };
    }

    static String sectionName(Exam exam, String section) {
        return switch (section) {
            case FULL -> "整套练习";
            case "listening" -> "听力";
            case "cloze" -> exam == Exam.KAOYAN ? "完形填空" : "选词填空";
            case "matching" -> exam == Exam.KAOYAN ? "新题型" : "信息匹配";
            case "reading1" -> exam == Exam.KAOYAN ? "阅读理解" : "仔细阅读 · 第一篇";
            case "reading2" -> "仔细阅读 · 第二篇";
            case "writing" -> "写作";
            case "translation" -> "翻译";
            case READING -> "阅读";
            case SUBJECTIVE -> "写作与翻译";
            default -> section.startsWith(SINGLE) ? "单题重练" : section;
        };
    }

    static JSONObject object(String text) {
        try { return new JSONObject(text); }
        catch (JSONException error) { return new JSONObject(); }
    }

    static JSONArray array(String text) {
        try { return new JSONArray(text); }
        catch (JSONException error) { return new JSONArray(); }
    }

    static String get(Cursor row, int column) { return row.isNull(column) ? "" : row.getString(column); }

    @Override public void close() { db.close(); }
}
