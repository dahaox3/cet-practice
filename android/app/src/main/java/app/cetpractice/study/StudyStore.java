package app.cetpractice.study;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class StudyStore extends SQLiteOpenHelper {
    private static final String ATTEMPT = "id,token,paper_key,scope,current_uid,answers,updated,submitted,audio_ms";
    private static final String BACKUP_FORMAT = "cet-practice-android";

    static final class Attempt {
        final long id;
        final String paper;
        final String scope;
        final JSONObject answers;
        String current;
        long updated;
        long submitted;
        int audioMs;

        Attempt(Cursor row) {
            id = row.getLong(0);
            paper = row.getString(2);
            scope = row.getString(3);
            current = row.getString(4);
            answers = QuestionBank.object(row.getString(5));
            updated = row.getLong(6);
            submitted = row.getLong(7);
            audioMs = row.getInt(8);
        }

        boolean finished() { return submitted > 0; }
        String answer(String uid) { return answers.optString(uid, ""); }

        int answered() {
            int count = 0;
            java.util.Iterator<String> keys = answers.keys();
            while (keys.hasNext()) if (!answer(keys.next()).trim().isEmpty()) count++;
            return count;
        }
    }

    record Review(String uid, int wrong, boolean favorite, String note) {}
    record Mark(String uid, String passage, String snippet) {}
    record Score(int correct, int wrong, int blank, int noKey, int subjective) {
        int accuracy() { return correct + wrong == 0 ? 0 : Math.round(100f * correct / (correct + wrong)); }
    }

    StudyStore(Context context) {
        super(context, "progress.db", null, 1);
        setWriteAheadLoggingEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE attempts(id INTEGER PRIMARY KEY,token TEXT UNIQUE NOT NULL,paper_key TEXT NOT NULL,"
                + "scope TEXT NOT NULL,current_uid TEXT NOT NULL,answers TEXT NOT NULL DEFAULT '{}',"
                + "updated INTEGER NOT NULL,submitted INTEGER NOT NULL DEFAULT 0,audio_ms INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX attempts_paper ON attempts(paper_key,scope,updated)");
        db.execSQL("CREATE TABLE reviews(uid TEXT PRIMARY KEY,wrong INTEGER NOT NULL DEFAULT 0,"
                + "favorite INTEGER NOT NULL DEFAULT 0,note TEXT NOT NULL DEFAULT '',updated INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE marks(uid TEXT NOT NULL,passage TEXT NOT NULL,snippet TEXT NOT NULL,"
                + "updated INTEGER NOT NULL,removed INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(passage,snippet))");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {}

    Attempt attempt(long id) {
        try (Cursor row = getReadableDatabase().rawQuery("SELECT " + ATTEMPT + " FROM attempts WHERE id=?",
                new String[]{Long.toString(id)})) {
            return row.moveToFirst() ? new Attempt(row) : null;
        }
    }

    Map<String, Attempt> latestByPaper() {
        Map<String, Attempt> result = new LinkedHashMap<>();
        try (Cursor rows = getReadableDatabase().rawQuery("SELECT " + ATTEMPT + " FROM attempts "
                + "ORDER BY updated DESC,id DESC", null)) {
            while (rows.moveToNext()) {
                String key = rows.getString(2);
                if (!result.containsKey(key)) result.put(key, new Attempt(rows));
            }
        }
        return result;
    }

    List<Attempt> attempts() {
        List<Attempt> attempts = new ArrayList<>();
        try (Cursor rows = getReadableDatabase().rawQuery("SELECT " + ATTEMPT + " FROM attempts "
                + "ORDER BY updated DESC,id DESC LIMIT 250", null)) {
            while (rows.moveToNext()) attempts.add(new Attempt(rows));
        }
        return attempts;
    }

    Attempt latest(String paper, String scope, boolean activeOnly) {
        String active = activeOnly ? " AND submitted=0" : "";
        try (Cursor row = getReadableDatabase().rawQuery("SELECT " + ATTEMPT + " FROM attempts "
                + "WHERE paper_key=? AND scope=?" + active + " ORDER BY updated DESC,id DESC LIMIT 1",
                new String[]{paper, scope})) {
            return row.moveToFirst() ? new Attempt(row) : null;
        }
    }

    Attempt start(String paper, String scope, String firstQuestion) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Attempt active = latest(paper, scope, true);
            if (active == null) {
                ContentValues values = new ContentValues();
                values.put("token", UUID.randomUUID().toString());
                values.put("paper_key", paper);
                values.put("scope", scope);
                values.put("current_uid", firstQuestion);
                values.put("updated", now());
                active = attempt(db.insertOrThrow("attempts", null, values));
            }
            db.setTransactionSuccessful();
            return active;
        } finally {
            db.endTransaction();
        }
    }

    void save(Attempt attempt, String uid, String answer) {
        if (attempt.finished()) return;
        attempt.current = uid;
        if (answer != null) {
            if (answer.trim().isEmpty()) attempt.answers.remove(uid);
            else put(attempt.answers, uid, answer);
        }
        attempt.updated = now();
        ContentValues values = new ContentValues();
        values.put("current_uid", uid);
        values.put("updated", attempt.updated);
        if (answer != null) values.put("answers", attempt.answers.toString());
        getWritableDatabase().update("attempts", values, "id=? AND submitted=0", idOf(attempt));
    }

    void saveAudio(Attempt attempt, int position) {
        if (attempt.finished() || attempt.audioMs == position) return;
        attempt.audioMs = position;
        ContentValues values = new ContentValues();
        values.put("audio_ms", position);
        getWritableDatabase().update("attempts", values, "id=? AND submitted=0", idOf(attempt));
    }

    void submit(Attempt attempt, List<QuestionBank.Question> questions) {
        if (attempt.finished()) return;
        long timestamp = now();
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues values = new ContentValues();
            values.put("submitted", timestamp);
            values.put("updated", timestamp);
            if (db.update("attempts", values, "id=? AND submitted=0", idOf(attempt)) > 0) {
                for (QuestionBank.Question question : questions) {
                    String answer = attempt.answer(question.uid());
                    if (question.subjective() || question.answer().isEmpty() || answer.isEmpty()) continue;
                    boolean correct = answer.equals(question.answer());
                    if (!correct) ensureReview(db, question.uid());
                    db.execSQL("UPDATE reviews SET wrong=" + (correct ? "0" : "wrong+1") + ",updated=? WHERE uid=?",
                            new Object[]{timestamp, question.uid()});
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        attempt.submitted = timestamp;
        attempt.updated = timestamp;
    }

    static Score score(Attempt attempt, List<QuestionBank.Question> questions) {
        int correct = 0;
        int wrong = 0;
        int blank = 0;
        int noKey = 0;
        int subjective = 0;
        for (QuestionBank.Question question : questions) {
            String answer = attempt.answer(question.uid());
            if (question.subjective()) subjective++;
            else if (question.answer().isEmpty()) noKey++;
            else if (answer.isEmpty()) blank++;
            else if (answer.equals(question.answer())) correct++;
            else wrong++;
        }
        return new Score(correct, wrong, blank, noKey, subjective);
    }

    Review review(String uid) {
        try (Cursor row = getReadableDatabase().rawQuery("SELECT uid,wrong,favorite,note FROM reviews WHERE uid=?",
                new String[]{uid})) {
            return row.moveToFirst() ? readReview(row) : new Review(uid, 0, false, "");
        }
    }

    List<Review> reviews(int tab) {
        String filter = switch (tab) {
            case 0 -> "wrong>0";
            case 1 -> "favorite=1";
            default -> "note<>''";
        };
        List<Review> result = new ArrayList<>();
        try (Cursor rows = getReadableDatabase().rawQuery("SELECT uid,wrong,favorite,note FROM reviews WHERE "
                + filter + " ORDER BY updated DESC", null)) {
            while (rows.moveToNext()) result.add(readReview(rows));
        }
        return result;
    }

    private static Review readReview(Cursor row) {
        return new Review(row.getString(0), row.getInt(1), row.getInt(2) == 1, row.getString(3));
    }

    void favorite(String uid, boolean favorite) { updateReview(uid, "favorite", favorite ? 1 : 0); }
    void note(String uid, String note) { updateReview(uid, "note", note.trim()); }

    private void updateReview(String uid, String field, Object value) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ensureReview(db, uid);
            db.execSQL("UPDATE reviews SET " + field + "=?,updated=? WHERE uid=?", new Object[]{value, now(), uid});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static void ensureReview(SQLiteDatabase db, String uid) {
        db.execSQL("INSERT OR IGNORE INTO reviews(uid,updated) VALUES(?,?)", new Object[]{uid, now()});
    }

    List<Mark> marks(String passage) {
        List<Mark> result = new ArrayList<>();
        String filter = passage == null ? "" : " AND passage=?";
        String[] args = passage == null ? null : new String[]{passage};
        try (Cursor rows = getReadableDatabase().rawQuery("SELECT uid,passage,snippet FROM marks WHERE removed=0"
                + filter + " ORDER BY updated DESC", args)) {
            while (rows.moveToNext()) result.add(new Mark(rows.getString(0), rows.getString(1), rows.getString(2)));
        }
        return result;
    }

    void mark(Mark mark, boolean removed) {
        ContentValues values = new ContentValues();
        values.put("uid", mark.uid());
        values.put("passage", mark.passage());
        values.put("snippet", mark.snippet());
        values.put("removed", removed ? 1 : 0);
        values.put("updated", now());
        getWritableDatabase().replaceOrThrow("marks", null, values);
    }

    JSONObject exportBackup() throws JSONException {
        SQLiteDatabase db = getReadableDatabase();
        JSONObject backup = new JSONObject();
        backup.put("format", BACKUP_FORMAT);
        backup.put("version", 1);
        db.beginTransaction();
        try {
            backup.put("attempts", dump(db, "SELECT " + ATTEMPT + " FROM attempts"));
            backup.put("reviews", dump(db, "SELECT * FROM reviews"));
            backup.put("marks", dump(db, "SELECT * FROM marks"));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return backup;
    }

    void restoreBackup(JSONObject backup) throws JSONException {
        if (!BACKUP_FORMAT.equals(backup.optString("format")) || backup.optInt("version") != 1) {
            throw new JSONException("请选择 Android 版导出的练习记录");
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            JSONArray attempts = backup.getJSONArray("attempts");
            for (int i = 0; i < attempts.length(); i++) {
                JSONObject row = attempts.getJSONObject(i);
                ContentValues values = new ContentValues();
                values.put("token", row.getString("token"));
                values.put("paper_key", row.getString("paper_key"));
                values.put("scope", row.getString("scope"));
                values.put("current_uid", row.getString("current_uid"));
                values.put("answers", new JSONObject(row.getString("answers")).toString());
                values.put("updated", row.getLong("updated"));
                values.put("submitted", row.getLong("submitted"));
                values.put("audio_ms", Math.max(0, row.optInt("audio_ms")));
                merge(db, "attempts", values, "token=?", new String[]{row.getString("token")});
            }
            JSONArray reviews = backup.getJSONArray("reviews");
            for (int i = 0; i < reviews.length(); i++) {
                JSONObject row = reviews.getJSONObject(i);
                ContentValues values = new ContentValues();
                values.put("uid", row.getString("uid"));
                values.put("wrong", Math.max(0, row.getInt("wrong")));
                values.put("favorite", row.getInt("favorite") == 1 ? 1 : 0);
                values.put("note", row.getString("note"));
                values.put("updated", row.getLong("updated"));
                merge(db, "reviews", values, "uid=?", new String[]{row.getString("uid")});
            }
            JSONArray marks = backup.getJSONArray("marks");
            for (int i = 0; i < marks.length(); i++) {
                JSONObject row = marks.getJSONObject(i);
                ContentValues values = new ContentValues();
                values.put("uid", row.getString("uid"));
                values.put("passage", row.getString("passage"));
                values.put("snippet", row.getString("snippet"));
                values.put("updated", row.getLong("updated"));
                values.put("removed", row.optInt("removed") == 1 ? 1 : 0);
                merge(db, "marks", values, "passage=? AND snippet=?",
                        new String[]{row.getString("passage"), row.getString("snippet")});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static void merge(SQLiteDatabase db, String table, ContentValues values, String where, String[] args) {
        if (db.insertWithOnConflict(table, null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1) return;
        String[] filters = java.util.Arrays.copyOf(args, args.length + 1);
        filters[args.length] = values.getAsString("updated");
        db.update(table, values, where + " AND updated<?", filters);
    }

    private static JSONArray dump(SQLiteDatabase db, String sql) throws JSONException {
        JSONArray rows = new JSONArray();
        try (Cursor cursor = db.rawQuery(sql, null)) {
            while (cursor.moveToNext()) {
                JSONObject row = new JSONObject();
                for (int col = 0; col < cursor.getColumnCount(); col++) {
                    Object value = cursor.getType(col) == Cursor.FIELD_TYPE_INTEGER ? cursor.getLong(col) : cursor.getString(col);
                    row.put(cursor.getColumnName(col), value);
                }
                rows.put(row);
            }
        }
        return rows;
    }

    private static void put(JSONObject object, String key, String value) {
        try { object.put(key, value); }
        catch (JSONException error) { throw new IllegalArgumentException(error); }
    }

    private static long now() { return System.currentTimeMillis(); }
    private static String[] idOf(Attempt attempt) { return new String[]{Long.toString(attempt.id)}; }
}
