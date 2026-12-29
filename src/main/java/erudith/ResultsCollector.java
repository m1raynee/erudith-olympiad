package erudith;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ResultsCollector {
    private static final String[] OUTPUT_FILES = {
            "participants.csv", "answers.csv", "completions.csv"
    };

    private ResultsCollector() {
    }

    static void export(List<Path> resultFiles, char[] password, Path outputDirectory) throws IOException {
        export(resultFiles, password, null, outputDirectory);
    }

    static void export(List<Path> resultFiles, char[] password, QuestionPackData pack,
            Path outputDirectory) throws IOException {
        try {
            if (resultFiles == null || resultFiles.isEmpty()) {
                throw new IOException("Выберите хотя бы один зашифрованный файл результатов (.enc).");
            }

            Set<String> participantIds = new HashSet<String>();
            Set<String> completedParticipantIds = new HashSet<String>();
            List<List<String>> participantExport = new ArrayList<List<String>>();
            List<List<String>> answerExport = new ArrayList<List<String>>();
            List<List<String>> completionExport = new ArrayList<List<String>>();
            Set<Path> uniqueFiles = new HashSet<Path>();

            for (Path resultFile : resultFiles) {
                Path normalized = resultFile.toAbsolutePath().normalize();
                if (!uniqueFiles.add(normalized)) {
                    throw new IOException("Файл выбран несколько раз: " + resultFile.getFileName());
                }
                String sourceFile = sourceFileLabel(normalized);
                ResultReader reader = new ResultReader(normalized, password.clone(), pack);
                Set<String> fileParticipantIds = new HashSet<String>();
                List<List<String>> people = reader.read("participants.csv");
                for (int i = 1; i < people.size(); i++) {
                    List<String> fields = people.get(i);
                    if (fields.size() == 7 || fields.size() == 8) {
                        throw new IOException("Запись участника не содержит категорию: " + sourceFile);
                    }
                    requireSize(fields, 9, "анкета участника");
                    String participantId = fields.get(0);
                    if (participantId.isEmpty() || !participantIds.add(participantId)) {
                        throw new IOException("Пустой или повторяющийся ID участника: " + participantId);
                    }
                    fileParticipantIds.add(participantId);
                    participantExport.add(prepend(sourceFile, fields));
                }

                List<List<String>> results = reader.read("completions.csv");
                for (int i = 1; i < results.size(); i++) {
                    List<String> row = results.get(i);
                    requireSize(row, 5, "завершение теста");
                    requireFileParticipant(participantIds, fileParticipantIds, row.get(0));
                    if (!completedParticipantIds.add(row.get(0))) {
                        throw new IOException("Для участника записано несколько итогов: " + row.get(0));
                    }
                    completionExport.add(new ArrayList<String>(row));
                }

                List<List<String>> answers = reader.read("answers.csv");
                for (int i = 1; i < answers.size(); i++) {
                    List<String> row = answers.get(i);
                    if (row.size() == 6) {
                        throw new IOException("Невозможно преобразовать устаревший текстовый ответ в номер: "
                                + sourceFile);
                    }
                    requireSize(row, 5, "ответ");
                    requireFileParticipant(participantIds, fileParticipantIds, row.get(0));
                    try {
                        int selectedAnswer = Integer.parseInt(row.get(2));
                        if (selectedAnswer < 1 || selectedAnswer > 3) {
                            throw new NumberFormatException();
                        }
                    } catch (NumberFormatException e) {
                        throw new IOException("Неверный номер выбранного ответа в файле: " + sourceFile, e);
                    }
                    answerExport.add(new ArrayList<String>(row));
                }
            }

            List<List<String>> participantRows = withHeader(
                    new String[] { "source_file", "participant_id", "started_at", "full_name", "school", "class",
                            "birth_year", "leader", "department", "category" },
                    participantExport);
            List<List<String>> answerRows = withHeader(
                    new String[] { "participant_id", "question_id", "selected_answer", "answered_at",
                            "elapsed_seconds" },
                    answerExport);
            List<List<String>> completionRows = withHeader(
                    new String[] { "participant_id", "completed_at", "correct_answers", "answered_questions",
                            "timed_out" },
                    completionExport);

            Map<String, List<List<String>>> output = new LinkedHashMap<String, List<List<String>>>();
            output.put("participants.csv", participantRows);
            output.put("answers.csv", answerRows);
            output.put("completions.csv", completionRows);
            writeOutputs(outputDirectory, output);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private static void requireFileParticipant(Set<String> participantIds, Set<String> fileParticipantIds, String id)
            throws IOException {
        if (!fileParticipantIds.contains(id)) {
            throw new IOException("Результат ссылается на неизвестного участника в файле: " + id);
        }
        if (!participantIds.contains(id)) {
            throw new IOException("Результат ссылается на неизвестного участника: " + id);
        }
    }

    private static void requireSize(List<String> row, int expected, String description) throws IOException {
        if (row.size() != expected) {
            throw new IOException("Повреждена запись (" + description + "): ожидалось полей " + expected
                    + ", получено " + row.size() + ".");
        }
    }

    private static List<String> prepend(String sourceFile, List<String> fields) {
        List<String> row = new ArrayList<String>(fields.size() + 1);
        row.add(sourceFile);
        row.addAll(fields);
        return row;
    }

    private static List<List<String>> withHeader(String[] header, List<List<String>> rows) {
        List<List<String>> result = new ArrayList<List<String>>(rows.size() + 1);
        result.add(Arrays.asList(header));
        result.addAll(rows);
        return result;
    }

    private static String sourceFileLabel(Path path) {
        Path parent = path.getParent();
        Path parentName = parent == null ? null : parent.getFileName();
        return parentName == null ? path.getFileName().toString()
                : parentName.toString() + "_" + path.getFileName().toString();
    }

    private static void writeOutputs(Path directory, Map<String, List<List<String>>> output) throws IOException {
        Files.createDirectories(directory);
        Map<String, Path> temporaryFiles = new LinkedHashMap<String, Path>();
        try {
            for (String filename : OUTPUT_FILES) {
                Path temporary = Files.createTempFile(directory, filename, ".tmp");
                temporaryFiles.put(filename, temporary);
                try (BufferedWriter writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8,
                        StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                    for (List<String> row : output.get(filename)) {
                        writeCsvRow(writer, row);
                    }
                }
            }
            for (String filename : OUTPUT_FILES) {
                Path target = directory.resolve(filename);
                try {
                    Files.move(temporaryFiles.get(filename), target, StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temporaryFiles.get(filename), target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } finally {
            for (Path temporary : temporaryFiles.values()) {
                Files.deleteIfExists(temporary);
            }
        }
    }

    private static void writeCsvRow(Writer writer, List<String> values) throws IOException {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                writer.write(',');
            }
            String value = values.get(i) == null ? "" : values.get(i);
            writer.write('"');
            writer.write(value.replace("\"", "\"\"").replace("\r", " ").replace("\n", " "));
            writer.write('"');
        }
        writer.write(System.lineSeparator());
    }
}
