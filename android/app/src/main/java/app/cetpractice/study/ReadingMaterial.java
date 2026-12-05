package app.cetpractice.study;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.cetpractice.study.QuestionBank.Material;
import app.cetpractice.study.QuestionBank.Question;

record ReadingMaterial(String original, String translation, boolean listening) {
    private static final Pattern PARAGRAPH = Pattern.compile("(?m)^P(\\d+)\\s+(?=[A-Za-z“‘\"\\d(])");
    private static final Pattern TRANSLATION_END = Pattern.compile("题目\\s*与\\s*逐题解析");
    private static final Pattern CHINESE = Pattern.compile("[\\u3400-\\u9fff]");
    private static final Pattern GLOSS = Pattern.compile("[（(][^()（）]*[）)]");

    static ReadingMaterial from(QuestionBank bank, Question question, Material material) {
        if (material == null) return new ReadingMaterial("", "", false);
        JSONObject content = material.content();
        if ("listening".equals(question.section())) {
            return listening(question, content.optJSONArray("groups"));
        }
        List<String> parts = new ArrayList<>();
        add(parts, content.optString("title"));
        add(parts, material.directions());
        JSONArray chain = content.optJSONArray("given_chain");
        if (chain != null && chain.length() > 0) {
            List<String> order = new ArrayList<>();
            for (int i = 0; i < chain.length(); i++) {
                JSONObject item = chain.optJSONObject(i);
                if (item == null) continue;
                order.add(item.has("given") ? item.optString("given") : "〔" + item.optInt("question") + "〕");
            }
            if (!order.isEmpty()) add(parts, String.join(" → ", order));
        }
        JSONArray paragraphs = content.optJSONArray("paragraphs");
        if (paragraphs != null && paragraphs.length() > 0) {
            add(paragraphs, parts, "label");
        } else if (content.optJSONArray("source_paragraphs") != null
                && content.optJSONArray("source_paragraphs").length() > 0) {
            add(content.optJSONArray("source_paragraphs"), parts, "");
        } else {
            add(parts, bank.formattedPassage(question, content.optString("passage")));
            add(parts, content.optString("passage2"));
            String prompt = content.optString("prompt");
            if (!prompt.equals(material.directions())) add(parts, prompt);
        }
        List<String> translation = new ArrayList<>();
        add(material.translation().optJSONArray("paragraphs"), translation, "");
        if (translation.isEmpty()) {
            translation.addAll(cetTranslation(material.translation().optString("passage_translation")));
        }
        String text = String.join("\n\n", parts).replaceAll("__\\((\\d+)\\)__", "〔$1〕");
        return new ReadingMaterial(text, String.join("\n\n", translation), false);
    }

    private static ReadingMaterial listening(Question question, JSONArray groups) {
        if (groups != null) {
            for (int i = 0; i < groups.length(); i++) {
                JSONObject group = groups.optJSONObject(i);
                if (group == null) continue;
                if (!question.group().equals(group.optString("key"))
                        && (question.number() < group.optInt("from") || question.number() > group.optInt("to"))) continue;
                List<String> english = new ArrayList<>();
                List<String> chinese = new ArrayList<>();
                JSONArray lines = group.optJSONArray("lines");
                if (lines != null) {
                    for (int j = 0; j < lines.length(); j++) {
                        JSONObject line = lines.optJSONObject(j);
                        if (line == null) continue;
                        String speaker = line.optString("speaker");
                        String en = line.optString("en");
                        String cn = line.optString("cn");
                        add(english, speaker.isEmpty() || en.isEmpty() ? en : speaker + ": " + en);
                        add(chinese, speaker.isEmpty() || cn.isEmpty() ? cn : speaker + "： " + cn);
                    }
                }
                return new ReadingMaterial(String.join("\n\n", english), String.join("\n\n", chinese), true);
            }
        }
        return new ReadingMaterial("", "", true);
    }

    private static void add(JSONArray items, List<String> parts, String field) {
        if (items == null) return;
        for (int i = 0; i < items.length(); i++) {
            Object item = items.opt(i);
            if (item instanceof JSONObject paragraph) {
                String label = field.isEmpty() ? "" : paragraph.optString(field);
                add(parts, label.isEmpty() ? paragraph.optString("text") : label + "　" + paragraph.optString("text"));
            } else if (item instanceof String value) {
                add(parts, value);
            }
        }
    }

    private static void add(List<String> parts, String value) {
        if (!value.trim().isEmpty()) parts.add(value.trim());
    }

    private static List<String> cetTranslation(String raw) {
        List<String> translations = new ArrayList<>();
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        Matcher end = TRANSLATION_END.matcher(text);
        if (end.find()) text = text.substring(0, end.start());
        Matcher starts = PARAGRAPH.matcher(text);
        List<Integer> positions = new ArrayList<>();
        List<Integer> contents = new ArrayList<>();
        while (starts.find()) {
            if (Integer.parseInt(starts.group(1)) != positions.size() + 1) return java.util.Collections.emptyList();
            positions.add(starts.start());
            contents.add(starts.end());
        }
        for (int i = 0; i < contents.size(); i++) {
            String paragraph = text.substring(contents.get(i), i + 1 == contents.size() ? text.length() : positions.get(i + 1));
            StringBuilder translated = new StringBuilder();
            for (String line : paragraph.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                String withoutGloss = GLOSS.matcher(trimmed).replaceAll("").replaceAll("\\s+", "");
                if (translated.length() == 0 && !mostlyChinese(withoutGloss)) continue;
                if (translated.length() > 0) translated.append('\n');
                translated.append(trimmed);
            }
            if (translated.length() == 0) return java.util.Collections.emptyList();
            translations.add(translated.toString());
        }
        return translations;
    }

    static boolean mostlyChinese(String value) {
        Matcher matcher = CHINESE.matcher(value);
        int characters = 0;
        while (matcher.find()) characters++;
        return characters > value.length() * .2;
    }
}
