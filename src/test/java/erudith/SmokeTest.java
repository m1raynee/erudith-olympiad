package erudith;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;

public final class SmokeTest {
    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("erudith-test-");
        Path junior = directory.resolve("junior.txt");
        Path middle = directory.resolve("middle.txt");
        Path senior = directory.resolve("senior.txt");
        Path encrypted = directory.resolve("questions.pack");
        try {
            writeQuestions(junior, "Junior question");
            writeQuestions(middle, "Middle question");
            writeQuestions(senior, "Senior question");
            char[] encryptionPassword = "test-passphrase".toCharArray();
            QuestionPack.encrypt(junior, middle, senior, encrypted, encryptionPassword);
            java.util.Map<Category, List<Question>> questionSets =
                    QuestionPack.decrypt(encrypted, "test-passphrase".toCharArray());
            check(questionSets.get(Category.JUNIOR).size() == 1, "junior questions should load");
            check(questionSets.get(Category.MIDDLE).size() == 1, "middle questions should load");
            check(questionSets.get(Category.SENIOR).size() == 1, "senior questions should load");
            check(questionSets.get(Category.MIDDLE).get(0).correctChoice == 1,
                    "correct answer index should be preserved");
            check(questionSets.get(Category.MIDDLE).get(0).id != questionSets.get(Category.SENIOR).get(0).id,
                    "question ids should be unique across categories");
            check(Category.forParticipant("4", 2016, 2026) == Category.JUNIOR,
                    "grade 4 should select junior questions");
            check(Category.forParticipant("5", 2016, 2026) == Category.MIDDLE,
                    "grade 5 should select middle questions");
            check(Category.forParticipant("9", 2016, 2026) == Category.SENIOR,
                    "grade 9 should select senior questions");
            check(Category.forParticipant("2 курс", 2016, 2026) == Category.SENIOR,
                    "college courses should select senior questions");
            check(Category.forParticipant("", 2016, 2026) == Category.JUNIOR,
                    "birth year should be used when class is empty");
            check(Category.forParticipant("Другое", 2015, 2026) == Category.MIDDLE,
                    "birth year should be used for the other class option");
            check(Category.forParticipant("", 2012, 2026) == Category.MIDDLE,
                    "age 14 should select middle questions");
            check(Category.forParticipant("", 2011, 2026) == Category.SENIOR,
                    "age 15 should select senior questions");

            boolean rejected = false;
            try {
                QuestionPack.decrypt(encrypted, "wrong-password".toCharArray());
            } catch (Exception expected) {
                rejected = true;
            }
            check(rejected, "wrong encryption password should be rejected");

            Path resultsDirectory = directory.resolve("results");
            DataStore store = new DataStore(resultsDirectory, "test-passphrase".toCharArray());
            Participant participant = new Participant("Фамилия, Имя", "Школа", "5", "2015", "Руководитель");
            store.register(participant);
            store.saveAnswer(participant, questionSets.get(Category.MIDDLE).get(0), "First, option", false, 4);
            store.complete(participant, 0, 1, false);
            check(store.read("participants.csv").get(1).get(2).equals("Фамилия, Имя"),
                    "CSV fields containing commas should round-trip");
            check(store.read("answers.csv").get(1).get(2).equals("First, option"),
                    "answer CSV fields containing commas should round-trip");
            Path exportDirectory = directory.resolve("csv-export");
            store.exportCsv(exportDirectory);
            check(Files.readAllLines(exportDirectory.resolve("participants.csv"), StandardCharsets.UTF_8)
                            .get(1).contains("Фамилия, Имя"),
                    "decrypted participant CSV should be exported");
            check(Files.readAllLines(exportDirectory.resolve("answers.csv"), StandardCharsets.UTF_8)
                            .get(1).contains("\"false\""),
                    "decrypted answer correctness should be exported");
            check(Files.readAllLines(exportDirectory.resolve("completions.csv"), StandardCharsets.UTF_8)
                            .get(1).contains("\"0\""),
                    "decrypted completion results should be exported");
            check(!new String(Files.readAllBytes(resultsDirectory.resolve("results.enc")), StandardCharsets.UTF_8)
                            .contains("Фамилия, Имя"),
                    "result file should not expose participant data as plaintext");
            boolean resultPasswordRejected = false;
            try {
                new DataStore(resultsDirectory, "wrong-password".toCharArray());
            } catch (Exception expected) {
                resultPasswordRejected = true;
            }
            check(resultPasswordRejected, "wrong result password should be rejected");

            Path emptyDirectory = directory.resolve("empty-results");
            boolean missingResultsRejected = false;
            try {
                new DataStore(emptyDirectory, "test-passphrase".toCharArray(), false);
            } catch (Exception expected) {
                missingResultsRejected = true;
            }
            check(missingResultsRejected, "admin mode should not initialize an empty result store");

            Path oldFormatDirectory = directory.resolve("old-format-results");
            Files.createDirectories(oldFormatDirectory);
            writeLegacyCsv(oldFormatDirectory, "participants.csv",
                    "\"participant_id\",\"started_at\",\"full_name\",\"school\",\"class\",\"birth_year\",\"leader\"\n"
                            + "\"old-id\",\"time\",\"Old participant\",\"School\",\"5\",\"2015\",\"Leader\"\n");
            DataStore freshStore = new DataStore(oldFormatDirectory, "fresh-pass".toCharArray());
            check(freshStore.read("participants.csv").isEmpty(),
                    "old CSV results should not be imported");
            check(Files.exists(oldFormatDirectory.resolve("participants.csv")),
                    "old CSV files should be left untouched");
            System.out.println("Smoke tests passed.");
        } finally {
            Files.deleteIfExists(encrypted);
            Files.deleteIfExists(junior);
            Files.deleteIfExists(middle);
            Files.deleteIfExists(senior);
            Path results = directory.resolve("results");
            if (Files.exists(results)) {
                try (java.util.stream.Stream<Path> files = Files.list(results)) {
                    for (Path file : (Iterable<Path>) files::iterator) {
                        Files.deleteIfExists(file);
                    }
                }
                Files.deleteIfExists(results);
            }
            Path csvExport = directory.resolve("csv-export");
            if (Files.exists(csvExport)) {
                try (java.util.stream.Stream<Path> files = Files.list(csvExport)) {
                    for (Path file : (Iterable<Path>) files::iterator) {
                        Files.deleteIfExists(file);
                    }
                }
                Files.deleteIfExists(csvExport);
            }
            Path oldFormatResults = directory.resolve("old-format-results");
            if (Files.exists(oldFormatResults)) {
                try (java.util.stream.Stream<Path> files = Files.list(oldFormatResults)) {
                    for (Path file : (Iterable<Path>) files::iterator) {
                        Files.deleteIfExists(file);
                    }
                }
                Files.deleteIfExists(oldFormatResults);
            }
            Files.deleteIfExists(directory.resolve("empty-results"));
            Files.deleteIfExists(directory);
        }
    }

    private static void writeQuestions(Path path, String question) throws Exception {
        String source = question + "\nFirst\nSecond\nThird\n2\n";
        Files.write(path, source.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeLegacyCsv(Path directory, String filename, String contents) throws Exception {
        Files.write(directory.resolve(filename), contents.getBytes(StandardCharsets.UTF_8));
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
