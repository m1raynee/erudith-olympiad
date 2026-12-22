package erudith;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public final class SmokeTest {
    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("erudith-test-");
        try {
            testEmbeddedLists(directory);
            testQuestionPacks(directory);
            testLegacyQuestionSource();
            testEncryptedCollection(directory);
            testOldPlaintextIsNotImported(directory);
            testClosePassword();
            System.out.println("Smoke tests passed.");
        } finally {
            deleteTree(directory);
        }
    }

    private static void testLegacyQuestionSource() throws Exception {
        String source = "1. Which city?\nа) Alpha;\nб) Beta;\nв) Gamma.\n2\n\n";
        List<Question> questions = QuestionPack.parseSource(source, 8);
        check(questions.size() == 1, "legacy format should load its question");
        check(questions.get(0).id == 9, "legacy question ids should preserve the provided offset");
        check(questions.get(0).text.equals("Which city?"), "legacy question numbering should be removed");
        check(questions.get(0).choices.equals(Arrays.asList("Alpha", "Beta", "Gamma")),
                "legacy option labels and trailing punctuation should be removed");
        check(questions.get(0).correctChoice == 1, "legacy correct answer should be converted to zero-based index");

        boolean rejected = false;
        try {
            QuestionPack.parseSource("1. Which city?\nа) Alpha;\nв) Gamma;\nв) Delta.\n2\n", 0);
        } catch (java.io.IOException expected) {
            rejected = true;
        }
        check(rejected, "legacy options should require the expected labels in order");
    }

    private static void testEmbeddedLists(Path directory) throws Exception {
        for (String name : Arrays.asList("class", "department", "school")) {
            List<String> values = Main.readLines(directory.resolve("missing").resolve(name));
            check(!values.isEmpty(), name + " list should load from the application resources");
        }
    }

    private static void testClosePassword() {
        char[] expected = "test-passphrase".toCharArray();
        char[] correct = "test-passphrase".toCharArray();
        char[] wrong = "wrong-passphrase".toCharArray();
        check(ParticipantWindow.verifyPassword(correct, expected), "close password should accept the exact password");
        check(!ParticipantWindow.verifyPassword(wrong, expected), "close password should reject a wrong password");
    }

    private static void testQuestionPacks(Path directory) throws Exception {
        Path junior = directory.resolve("junior.txt");
        Path middle = directory.resolve("middle.txt");
        Path senior = directory.resolve("senior.txt");
        Path encrypted = directory.resolve("questions.pack");
        writeQuestions(junior, "Junior question");
        writeQuestions(middle, "Middle question");
        writeQuestions(senior, "Senior question");
        QuestionPackBuilder.encrypt(junior, middle, senior, encrypted, "test-passphrase".toCharArray());

        Map<Category, List<Question>> questionSets =
                QuestionPack.decrypt(encrypted, "test-passphrase".toCharArray());
        check(questionSets.get(Category.JUNIOR).size() == 1, "junior questions should load");
        check(questionSets.get(Category.MIDDLE).size() == 1, "middle questions should load");
        check(questionSets.get(Category.SENIOR).size() == 1, "senior questions should load");
        check(questionSets.get(Category.MIDDLE).get(0).correctChoice == 1,
                "correct answer index should be preserved");
        check(questionSets.get(Category.MIDDLE).get(0).id != questionSets.get(Category.SENIOR).get(0).id,
                "question ids should be unique across categories");
        check(QuestionPackBuilder.validateSources(junior, middle, senior).size() == 3,
                "all three category sources should validate");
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
        check(rejected, "wrong question-pack password should be rejected");
    }

    private static void testEncryptedCollection(Path directory) throws Exception {
        Path firstDirectory = directory.resolve("branch-one");
        Path secondDirectory = directory.resolve("branch-two");
        DataStore firstStore = new DataStore(firstDirectory, "test-passphrase".toCharArray());
        DataStore secondStore = new DataStore(secondDirectory, "test-passphrase".toCharArray());
        Participant first = new Participant("Фамилия, Имя", "Школа", "5", "2015", "Руководитель",
                "Подразделение 1");
        Participant second = new Participant("Другой участник", "Другая школа", "9", "", "Другой руководитель",
                "Подразделение 2");
        Question question = new Question(10, "Question", Arrays.asList("First", "Second", "Third"), 1);
        firstStore.register(first);
        firstStore.saveAnswer(first, question, "First, option", false, 4);
        firstStore.complete(first, 0, 1, false);
        secondStore.register(second);
        secondStore.saveAnswer(second, question, "Second", true, 6);
        secondStore.complete(second, 1, 1, true);

        ResultReader reader = new ResultReader(firstDirectory.resolve("results.enc"), "test-passphrase".toCharArray());
        List<List<String>> participants = reader.read("participants.csv");
        check(participants.get(1).get(2).equals("Фамилия, Имя"), "participant CSV fields should round-trip");
        check(participants.get(1).get(7).equals("Подразделение 1"), "department should be saved");
        check(reader.read("answers.csv").get(1).get(2).equals("First, option"),
                "answer CSV fields containing commas should round-trip");

        boolean resultPasswordRejected = false;
        try {
            new DataStore(firstDirectory, "wrong-password".toCharArray());
        } catch (Exception expected) {
            resultPasswordRejected = true;
        }
        check(resultPasswordRejected, "wrong result password should be rejected");
        boolean readerPasswordRejected = false;
        try {
            new ResultReader(firstDirectory.resolve("results.enc"), "wrong-password".toCharArray());
        } catch (Exception expected) {
            readerPasswordRejected = true;
        }
        check(readerPasswordRejected, "collector should reject a wrong result password");
        check(!new String(Files.readAllBytes(firstDirectory.resolve("results.enc")), StandardCharsets.UTF_8)
                        .contains("Фамилия, Имя"),
                "result file should not expose participant data as plaintext");

        Path exportDirectory = directory.resolve("merged-csv");
        ResultsCollector.export(Arrays.asList(firstDirectory.resolve("results.enc"),
                secondDirectory.resolve("results.enc")), "test-passphrase".toCharArray(), exportDirectory);
        List<String> summary = Files.readAllLines(exportDirectory.resolve("summary.csv"), StandardCharsets.UTF_8);
        List<String> answerRows = Files.readAllLines(exportDirectory.resolve("answers.csv"), StandardCharsets.UTF_8);
        List<String> participantRows = Files.readAllLines(exportDirectory.resolve("participants.csv"),
                StandardCharsets.UTF_8);
        List<String> completionRows = Files.readAllLines(exportDirectory.resolve("completions.csv"),
                StandardCharsets.UTF_8);
        check(summary.size() == 3, "summary should contain both participants");
        check(summary.get(1).contains("\"Подразделение 1\"")
                        && summary.get(2).contains("\"Подразделение 2\""),
                "summary should retain department values");
        check(participantRows.size() == 3 && answerRows.size() == 3 && completionRows.size() == 3,
                "all detailed exports should contain the merged rows");
        check(answerRows.get(1).contains("\"Подразделение 1\"")
                        && answerRows.get(2).contains("\"Подразделение 2\""),
                "answers should be associated with the right department");
        check(Files.readAllLines(exportDirectory.resolve("answers.csv"), StandardCharsets.UTF_8).get(1)
                        .contains("\"false\""),
                "answer correctness should be exported");
        check(completionRows.get(1).contains("\"0\"") && completionRows.get(2).contains("\"1\""),
                "completion scores should be exported");
    }

    private static void testOldPlaintextIsNotImported(Path directory) throws Exception {
        Path oldFormatDirectory = directory.resolve("old-format-results");
        Files.createDirectories(oldFormatDirectory);
        Path oldCsv = oldFormatDirectory.resolve("participants.csv");
        Files.write(oldCsv, ("\"participant_id\",\"started_at\",\"full_name\",\"school\",\"class\","
                + "\"birth_year\",\"leader\"\n\"old-id\",\"time\",\"Old participant\",\"School\",\"5\","
                + "\"2015\",\"Leader\"\n").getBytes(StandardCharsets.UTF_8));

        new DataStore(oldFormatDirectory, "fresh-pass".toCharArray());
        ResultReader reader = new ResultReader(oldFormatDirectory.resolve("results.enc"), "fresh-pass".toCharArray());
        check(reader.read("participants.csv").size() == 1, "old plaintext results should not be imported");
        check(Files.exists(oldCsv), "old plaintext CSV files should be left untouched");
    }

    private static void writeQuestions(Path path, String question) throws Exception {
        String source = question + "\nFirst\nSecond\nThird\n2\n";
        Files.write(path, source.getBytes(StandardCharsets.UTF_8));
    }

    private static void deleteTree(Path directory) throws Exception {
        try (Stream<Path> paths = Files.walk(directory)) {
            Path[] entries = paths.sorted((left, right) -> right.compareTo(left)).toArray(Path[]::new);
            for (Path entry : entries) {
                Files.deleteIfExists(entry);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
