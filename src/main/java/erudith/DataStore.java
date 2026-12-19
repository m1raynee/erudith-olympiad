package erudith;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

final class DataStore {
    private final Path directory;

    DataStore(Path directory) throws IOException {
        this.directory = directory;
        Files.createDirectories(directory);
    }

    synchronized void register(Participant participant) throws IOException {
        append("participants.csv",
                new String[]{"participant_id", "started_at", "full_name", "school", "class", "birth_year", "leader"},
                new String[]{participant.id, Instant.now().toString(), participant.name, participant.school,
                        participant.grade, participant.birthYear, participant.leader});
    }

    synchronized void saveAnswer(Participant participant, Question question, String answer,
                                 boolean correct, long elapsedSeconds) throws IOException {
        append("answers.csv",
                new String[]{"participant_id", "question_id", "selected_answer", "correct", "answered_at", "elapsed_seconds"},
                new String[]{participant.id, Integer.toString(question.id), answer,
                        Boolean.toString(correct), Instant.now().toString(), Long.toString(elapsedSeconds)});
    }

    synchronized void complete(Participant participant, int score, int total, boolean timedOut) throws IOException {
        append("completions.csv",
                new String[]{"participant_id", "completed_at", "correct_answers", "total_questions", "timed_out"},
                new String[]{participant.id, Instant.now().toString(), Integer.toString(score),
                        Integer.toString(total), Boolean.toString(timedOut)});
    }

    synchronized List<List<String>> read(String filename) throws IOException {
        Path file = directory.resolve(filename);
        if (!Files.exists(file)) {
            return Collections.emptyList();
        }
        List<List<String>> rows = new ArrayList<List<String>>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            rows.add(parseCsvLine(line));
        }
        return rows;
    }

    private void append(String filename, String[] header, String[] values) throws IOException {
        Path file = directory.resolve(filename);
        boolean needsHeader = !Files.exists(file) || Files.size(file) == 0;
        try (BufferedWriter writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            if (needsHeader) {
                writeCsvRow(writer, header);
            }
            writeCsvRow(writer, values);
            writer.flush();
        }
    }

    private static void writeCsvRow(Writer writer, String[] values) throws IOException {
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                writer.write(',');
            }
            String value = values[i] == null ? "" : values[i];
            writer.write('"');
            writer.write(value.replace("\"", "\"\"").replace("\r", " ").replace("\n", " "));
            writer.write('"');
        }
        writer.write(System.lineSeparator());
    }

    private static List<String> parseCsvLine(String line) throws IOException {
        List<String> fields = new ArrayList<String>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char current = line.charAt(i);
            if (quoted && current == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                field.append('"');
                i++;
            } else if (current == '"') {
                quoted = !quoted;
            } else if (current == ',' && !quoted) {
                fields.add(field.toString());
                field.setLength(0);
            } else {
                field.append(current);
            }
        }
        if (quoted) {
            throw new IOException("Повреждена строка CSV статистики.");
        }
        fields.add(field.toString());
        return fields;
    }
}

final class Participant {
    final String id = UUID.randomUUID().toString();
    final String name;
    final String school;
    final String grade;
    final String birthYear;
    final String leader;

    Participant(String name, String school, String grade, String birthYear, String leader) {
        this.name = name;
        this.school = school;
        this.grade = grade;
        this.birthYear = birthYear;
        this.leader = leader;
    }
}
