package erudith;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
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
            testCustomPackConfiguration(directory);
            testVersionOnePackCompatibility();
            testVersionTwoPackCompatibility();
            testVersionThreePackCompatibility();
            testLegacyQuestionSource();
            testEncryptedCollection(directory);
            testVersionTwoResults(directory);
            testOldPlaintextIsNotImported(directory);
            testClosePassword();
            testQuestionElapsedTime();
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
        for (String name : Arrays.asList("department.txt", "school.txt")) {
            List<String> values = Main.readLines(directory.resolve("missing").resolve(name));
            check(!values.isEmpty(), name + " list should load from the application resources");
        }
        List<String> expectedGrades = new java.util.ArrayList<String>();
        for (int grade = 1; grade <= 11; grade++) {
            expectedGrades.add(Integer.toString(grade));
        }
        expectedGrades.addAll(Arrays.asList("1 курс", "2 курс", "3 курс", "Другое"));
        check(Main.gradeOptions().equals(expectedGrades), "class and course selections should be hardcoded");
        check(Main.classOptions().size() == 11, "schools should offer eleven class options");
        check(Main.courseOptions().equals(Arrays.asList("1 курс", "2 курс", "3 курс")),
                "institutions should offer three course options");
        check(ParticipantWindow.isCourseInstitution("Техникум ВИТИ НИЯУ МИФИ"),
                "technicums should switch to course mode");
        check(ParticipantWindow.isCourseInstitution("ВИТИ НИЯУ МИФИ"),
                "university institutes should switch to course mode");
        check(!ParticipantWindow.isCourseInstitution("МБОУ СШ №1"),
                "ordinary schools should remain in class mode");
    }

    private static void testClosePassword() {
        char[] expected = "test-passphrase".toCharArray();
        char[] correct = "test-passphrase".toCharArray();
        char[] wrong = "wrong-passphrase".toCharArray();
        check(ParticipantWindow.verifyPassword(correct, expected), "close password should accept the exact password");
        check(!ParticipantWindow.verifyPassword(wrong, expected), "close password should reject a wrong password");
    }

    private static void testQuestionElapsedTime() {
        check(ParticipantWindow.elapsedSeconds(1000, 5000) == 4,
                "elapsed time should be measured from the current question start");
        check(ParticipantWindow.elapsedSeconds(5000, 8000) == 3,
                "the next question elapsed time should restart from the previous answer");
        check(ParticipantWindow.elapsedSeconds(8000, 7000) == 0,
                "elapsed time should not become negative if the clock moves backwards");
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

        QuestionPackData pack = QuestionPack.decrypt(encrypted, "test-passphrase".toCharArray());
        Map<Category, List<Question>> questionSets = pack.questionSets;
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
        check(!Category.requiresBirthYear(Category.legacyCategories(), "2 курс"),
                "course selections should use their mapped class numbers");
        check(Category.forParticipant("2 курс", 0, 2026) == Category.SENIOR,
                "course selections should map to class numbers 12 through 14");
        check(Category.requiresBirthYear(Category.legacyCategories(), "15"),
                "class number 15 should not be supported");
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

    private static void testCustomPackConfiguration(Path directory) throws Exception {
        Path first = directory.resolve("custom-first.txt");
        Path second = directory.resolve("custom-second.txt");
        Path encrypted = directory.resolve("custom.pack");
        writeQuestions(first, "First custom question");
        writeQuestions(second, "Second custom question");

        Category younger = new Category("Юные", 0, 10, 1, 4);
        Category older = new Category("Взрослые", 11, Integer.MAX_VALUE, 5, 14);
        List<QuestionPackBuilder.CategorySource> sources = Arrays.asList(
                new QuestionPackBuilder.CategorySource(younger, first),
                new QuestionPackBuilder.CategorySource(older, second));
        QuestionPackBuilder.encrypt(sources, encrypted, false, true, "custom-pass".toCharArray());

        QuestionPackData pack = QuestionPack.decrypt(encrypted, "custom-pass".toCharArray());
        check(pack.categories.size() == 2, "custom pack should preserve its configured categories");
        check(!pack.shuffleQuestions && pack.shuffleAnswers,
                "custom pack should preserve both independent shuffle settings");
        check(Category.forParticipant(pack.categories, "4", 0, 2026).equals(younger),
                "class ranges should select the configured category");
        check(!Category.requiresBirthYear(pack.categories, "2 курс"),
                "custom packs should route course labels through classes 12-14");
        check(Category.forParticipant(pack.categories, "2 курс", 0, 2026).equals(older),
                "course labels should use the configured numeric class range");
        check(Category.forParticipant(pack.categories, "Другое", 2016, 2026).equals(younger),
                "inclusive age-range upper bounds should select the expected category");
        check(Category.forParticipant(pack.categories, "Другое", 2015, 2026).equals(older),
                "inclusive age-range lower bounds should select the expected category");

        boolean gapRejected = false;
        try {
            Category.validateDefinitions(Arrays.asList(younger,
                    new Category("Взрослые", 12, Integer.MAX_VALUE, 5, 14)));
        } catch (java.io.IOException expected) {
            gapRejected = true;
        }
        check(gapRejected, "age ranges with gaps should be rejected");
    }

    private static void testVersionOnePackCompatibility() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(1);
        for (Category category : Category.legacyCategories()) {
            output.writeInt(1);
            writePackString(output, category.label + " question");
            writePackString(output, "First");
            writePackString(output, "Second");
            writePackString(output, "Third");
            output.writeInt(1);
        }
        output.flush();

        QuestionPackData pack = QuestionPack.deserialize(bytes.toByteArray());
        check(pack.categories.size() == 3, "version-one packs should retain their three standard categories");
        check(pack.shuffleQuestions && pack.shuffleAnswers,
                "version-one packs should preserve the original always-shuffle behavior");
        check(pack.questionSets.get(Category.MIDDLE).get(0).correctChoice == 1,
                "version-one question data should remain readable");
    }

    private static void testVersionTwoPackCompatibility() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(2);
        output.writeBoolean(true);
        output.writeBoolean(true);
        List<Category> categories = Category.legacyCategories();
        output.writeInt(categories.size());
        int[][] oldGradeRanges = { { 1, 4 }, { 5, 8 }, { 9, 11 } };
        for (int i = 0; i < categories.size(); i++) {
            Category category = categories.get(i);
            writePackString(output, category.label);
            output.writeInt(category.minimumAge);
            output.writeInt(category.maximumAge);
            output.writeInt(oldGradeRanges[i][0]);
            output.writeInt(oldGradeRanges[i][1]);
            output.writeInt(i == 2 ? 1 : 0);
            output.writeInt(i == 2 ? 3 : 0);
            output.writeInt(1);
            writePackString(output, category.label + " question");
            writePackString(output, "First");
            writePackString(output, "Second");
            writePackString(output, "Third");
            output.writeInt(1);
        }
        output.flush();

        QuestionPackData pack = QuestionPack.deserialize(bytes.toByteArray());
        check(pack.categories.size() == 3, "version-two packs should remain readable");
        check(!Category.requiresBirthYear(pack.categories, "2 курс"),
                "version-two course ranges should migrate to class numbers");
        check(Category.forParticipant(pack.categories, "3 курс", 0, 2026).label.equals(Category.SENIOR.label),
                "legacy course mappings should retain their category after migration");
    }

    private static void testVersionThreePackCompatibility() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(3);
        output.writeBoolean(true);
        output.writeBoolean(true);
        List<Category> categories = Category.legacyCategories();
        int[][] oldGradeRanges = { { 1, 4 }, { 5, 8 }, { 9, 11 } };
        output.writeInt(categories.size());
        for (int i = 0; i < categories.size(); i++) {
            Category category = categories.get(i);
            writePackString(output, category.label);
            output.writeInt(category.minimumAge);
            output.writeInt(category.maximumAge);
            output.writeInt(oldGradeRanges[i][0]);
            output.writeInt(oldGradeRanges[i][1]);
            output.writeInt(1);
            writePackString(output, category.label + " question");
            writePackString(output, "First");
            writePackString(output, "Second");
            writePackString(output, "Third");
            output.writeInt(1);
        }
        output.flush();

        QuestionPackData pack = QuestionPack.deserialize(bytes.toByteArray());
        check(!Category.requiresBirthYear(pack.categories, "1 курс"),
                "version-three packs should migrate to support course class numbers");
        check(Category.forParticipant(pack.categories, "1 курс", 0, 2026).label.equals(Category.SENIOR.label),
                "version-three courses should map to the last school-grade category");
    }

    private static void testEncryptedCollection(Path directory) throws Exception {
        check(DataStore.resultFileName("Station 1/West").equals("results_Station_1_West.enc"),
                "station names should be made safe for result filenames");
        check(DataStore.resultFileName(" ").matches("results_[a-f0-9]{32}\\.enc"),
                "an empty station name should get a random result filename");

        Path namedDirectory = directory.resolve("named-station");
        new DataStore(namedDirectory, "Station One", "test-passphrase".toCharArray());
        check(Files.exists(namedDirectory.resolve("results_Station_One.enc")),
                "the station name should be included in the result filename");

        Path firstDirectory = directory.resolve("branch-one");
        Path secondDirectory = directory.resolve("branch-two");
        DataStore firstStore = new DataStore(firstDirectory, "test-passphrase".toCharArray());
        DataStore secondStore = new DataStore(secondDirectory, "test-passphrase".toCharArray());
        Participant first = new Participant("Фамилия, Имя", "Школа", "5", "2015", "Руководитель",
                "Подразделение 1", "Средняя");
        Participant second = new Participant("Другой участник", "Другая школа", "9", "", "Другой руководитель",
                "Подразделение 2", "Старшая");
        Question question = new Question(10, "Question", Arrays.asList("First", "Second", "Third"), 1);
        firstStore.register(first);
        firstStore.saveAnswer(first, question, 2, 4);
        firstStore.complete(first, 0, 1, false);
        secondStore.register(second);
        secondStore.saveAnswer(second, question, 3, 6);
        secondStore.complete(second, 1, 1, true);

        ResultReader reader = new ResultReader(firstDirectory.resolve("results.enc"), "test-passphrase".toCharArray());
        List<List<String>> participants = reader.read("participants.csv");
        check(participants.get(1).get(2).equals("Фамилия, Имя"), "participant CSV fields should round-trip");
        check(participants.get(1).get(7).equals("Подразделение 1"), "department should be saved");
        check(participants.get(1).get(8).equals("Средняя"), "participant category should be saved");
        check(reader.read("answers.csv").get(1).get(2).equals("2"), "selected answer number should be saved");
        check(reader.read("completions.csv").get(1).get(3).equals("1"),
                "completion should store the number of answered questions");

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
        List<String> answerRows = Files.readAllLines(exportDirectory.resolve("answers.csv"), StandardCharsets.UTF_8);
        List<String> participantRows = Files.readAllLines(exportDirectory.resolve("participants.csv"),
                StandardCharsets.UTF_8);
        List<String> completionRows = Files.readAllLines(exportDirectory.resolve("completions.csv"),
                StandardCharsets.UTF_8);
        check(!Files.exists(exportDirectory.resolve("summary.csv")), "summary should not be exported");
        check(participantRows.size() == 3 && answerRows.size() == 3 && completionRows.size() == 3,
                "all detailed exports should contain the merged rows");
        check(participantRows.get(0).equals("\"source_file\",\"participant_id\",\"started_at\",\"full_name\","
                        + "\"school\",\"class\",\"birth_year\",\"leader\",\"department\",\"category\""),
                "participants should include source, department, and category");
        check(answerRows.get(0).equals("\"participant_id\",\"question_id\",\"selected_answer\","
                        + "\"answered_at\",\"elapsed_seconds\""),
                "answers should omit source, department, and correctness");
        check(answerRows.get(1).contains("\"2\"") && answerRows.get(2).contains("\"3\""),
                "answers should export selected option numbers");
        check(completionRows.get(0).equals("\"participant_id\",\"completed_at\",\"correct_answers\","
                        + "\"answered_questions\",\"timed_out\""),
                "completions should name the answered question count");
        check(completionRows.get(1).contains("\"0\"") && completionRows.get(2).contains("\"1\""),
                "completion scores should be exported");
        check(completionRows.get(2).contains("\"1\"") && completionRows.get(2).contains("\"true\""),
                "timed-out completion should retain its answered question count");
    }

    private static void testVersionTwoResults(Path directory) throws Exception {
        Path resultDirectory = directory.resolve("results-v2");
        List<Category> categories = Category.legacyCategories();
        Map<Category, List<Question>> sets = new java.util.LinkedHashMap<Category, List<Question>>();
        for (Category category : categories) {
            List<Question> questions = Arrays.asList(
                    new Question(1, "Question", Arrays.asList("A", "B", "C"), 1));
            sets.put(category, questions);
        }
        QuestionPackData pack = new QuestionPackData(categories, sets, true, true);
        DataStore store = new DataStore(resultDirectory, "V2 Station",
                "test-passphrase".toCharArray(), pack, "Подразделение", 60);
        Participant participant = new Participant("Участник", "Школа", "5", "2015",
                "Руководитель", "Подразделение", "Средняя");
        store.register(participant);
        long started = System.currentTimeMillis();
        store.beginTest(participant, started);
        store.saveAnswer(participant, 0, 1, started + 3000);
        store.complete(participant, 1, 1, false);

        ResultReader reader = new ResultReader(
                resultDirectory.resolve("results_V2_Station.enc"),
                "test-passphrase".toCharArray(), pack);
        check(reader.read("participants.csv").size() == 2,
                "v2 registration should produce a participant row");
        check(reader.read("answers.csv").size() == 2,
                "v2 completion should restore an answer row");
        check(reader.read("answers.csv").get(1).get(2).equals("2"),
                "v2 should restore the original answer index");
        check(reader.read("completions.csv").get(1).get(2).equals("1"),
                "v2 should calculate the correct score");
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

    private static void writePackString(DataOutputStream output, String value) throws Exception {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        output.writeInt(bytes.length);
        output.write(bytes);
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
