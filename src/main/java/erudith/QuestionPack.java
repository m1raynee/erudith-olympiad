package erudith;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

final class QuestionPack {
    private static final byte[] MAGIC = "ERUDITH2".getBytes(StandardCharsets.US_ASCII);
    private static final String[] LEGACY_CHOICE_LABELS = { "а)", "б)", "в)" };
    private static final int SALT_SIZE = 16;
    private static final int NONCE_SIZE = 12;
    private static final int ITERATIONS = 150000;
    private static final int MAX_QUESTIONS_PER_CATEGORY = 100000;
    private static final int MAX_TEXT_BYTES = 1000000;

    private QuestionPack() {
    }

    static QuestionPackData decrypt(Path path, char[] password) throws Exception {
        byte[] file = Files.readAllBytes(path);
        if (file.length < MAGIC.length + SALT_SIZE + NONCE_SIZE + 16) {
            throw new IOException("Файл пакета вопросов поврежден или имеет неверный формат.");
        }
        ByteBuffer input = ByteBuffer.wrap(file);
        byte[] magic = new byte[MAGIC.length];
        input.get(magic);
        if (!Arrays.equals(MAGIC, magic)) {
            throw new IOException("Файл не является зашифрованным пакетом Erudith.");
        }
        byte[] salt = new byte[SALT_SIZE];
        byte[] nonce = new byte[NONCE_SIZE];
        input.get(salt);
        input.get(nonce);
        byte[] encrypted = new byte[input.remaining()];
        input.get(encrypted);
        byte[] plaintext;
        try {
            plaintext = crypt(Cipher.DECRYPT_MODE, encrypted, password, salt, nonce);
        } catch (AEADBadTagException e) {
            throw new IOException("Не удалось расшифровать пакет: неверный пароль или файл поврежден.", e);
        }
        return deserialize(plaintext);
    }

    static byte[] canonicalHash(QuestionPackData pack) throws IOException {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeUTF("ERUDITH-PACK-CANONICAL-V1");
            output.writeBoolean(pack.shuffleQuestions);
            output.writeBoolean(pack.shuffleAnswers);
            output.writeInt(pack.categories.size());
            for (Category category : pack.categories) {
                writeCanonicalString(output, category.label);
                output.writeInt(category.minimumAge);
                output.writeInt(category.maximumAge);
                output.writeInt(category.gradeRanges.size());
                for (GradeRange range : category.gradeRanges) {
                    output.writeInt(range.minimum);
                    output.writeInt(range.maximum);
                }
                List<Question> questions = pack.questionSets.get(category);
                output.writeInt(questions.size());
                for (Question question : questions) {
                    writeCanonicalString(output, question.text);
                    for (String choice : question.choices) {
                        writeCanonicalString(output, choice);
                    }
                    output.writeInt(question.correctChoice);
                }
            }
            output.flush();
            return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("Алгоритм SHA-256 недоступен.", e);
        }
    }

    private static void writeCanonicalString(DataOutputStream output, String value) throws IOException {
        byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
        output.writeInt(utf8.length);
        output.write(utf8);
    }

    static QuestionPackData deserialize(byte[] plaintext) throws IOException {
        DataInputStream input = new DataInputStream(new ByteArrayInputStream(plaintext));
        int version = input.readInt();
        QuestionPackData result;
        if (version == 1) {
            result = deserializeVersionOne(input);
        } else if (version == 2) {
            result = deserializeConfiguredCategories(input, 2);
        } else if (version == 3) {
            result = deserializeConfiguredCategories(input, 3);
        } else if (version == 4) {
            result = deserializeConfiguredCategories(input, 4);
        } else if (version == 5) {
            result = deserializeV5(input);
        } else {
            throw new IOException("Версия содержимого пакета вопросов не поддерживается.");
        }

        if (input.available() != 0) {
            throw new IOException("Пакет содержит лишние данные и не может быть загружен.");
        }
        return result;
    }

    private static QuestionPackData deserializeVersionOne(DataInputStream input) throws IOException {
        List<Category> categories = Category.legacyCategories();
        Map<Category, List<Question>> questionSets = new LinkedHashMap<Category, List<Question>>();
        int offset = 0;
        for (Category category : categories) {
            int count = readQuestionCount(input, category);
            List<Question> questions = readQuestions(input, count, offset);
            questionSets.put(category, questions);
            offset += count;
        }
        return new QuestionPackData(categories, questionSets, true, true);
    }

    private static QuestionPackData deserializeConfiguredCategories(DataInputStream input, int version)
            throws IOException {
        boolean shuffleQuestions = input.readBoolean();
        boolean shuffleAnswers = input.readBoolean();
        int categoryCount = input.readInt();
        if (categoryCount < 1 || categoryCount > 100) {
            throw new IOException("В пакете неверное число категорий.");
        }
        List<Category> categories = new ArrayList<Category>(categoryCount);
        Map<Category, List<Question>> questionSets = new LinkedHashMap<Category, List<Question>>();
        int offset = 0;
        for (int i = 0; i < categoryCount; i++) {
            String label = readString(input);
            int minimumAge = input.readInt();
            int maximumAge = input.readInt();
            List<GradeRange> gradeRanges = new ArrayList<GradeRange>();
            if (version == 2) {
                addGradeRange(gradeRanges, input.readInt(), input.readInt());
                addLegacyCourseRange(gradeRanges, input.readInt(), input.readInt());
            } else if (version == 3) {
                addGradeRange(gradeRanges, input.readInt(), input.readInt());
            } else {
                int rangeCount = input.readInt();
                if (rangeCount < 0 || rangeCount > 14) {
                    throw new IOException("В пакете указано неверное число диапазонов классов.");
                }
                for (int range = 0; range < rangeCount; range++) {
                    addGradeRange(gradeRanges, input.readInt(), input.readInt());
                }
            }
            Category category = new Category(label, minimumAge, maximumAge, gradeRanges);
            categories.add(category);
            int count = readQuestionCount(input, category);
            questionSets.put(category, readQuestions(input, count, offset));
            offset += count;
        }
        if (version == 3) {
            addCourseClassNumbers(categories, questionSets);
        }
        Category.validateDefinitions(categories);
        return new QuestionPackData(categories, questionSets, shuffleQuestions, shuffleAnswers);
    }

    private static void addGradeRange(List<GradeRange> ranges, int minimum, int maximum) {
        if (minimum != 0 || maximum != 0) {
            ranges.add(new GradeRange(minimum, maximum));
        }
    }

    private static void addLegacyCourseRange(List<GradeRange> ranges, int minimum, int maximum) throws IOException {
        if ((minimum == 0) != (maximum == 0)
                || (minimum != 0 && (minimum < 1 || maximum > 3 || maximum < minimum))) {
            throw new IOException("Старый пак содержит некорректный диапазон курсов.");
        }
        if (minimum > 0) {
            ranges.add(new GradeRange(minimum + 11, maximum + 11));
        }
    }

    private static void addCourseClassNumbers(List<Category> categories,
            Map<Category, List<Question>> questionSets) throws IOException {
        Category target = null;
        int targetIndex = -1;
        for (int i = 0; i < categories.size(); i++) {
            if (categories.get(i).hasGrade(11)) {
                target = categories.get(i);
                targetIndex = i;
                break;
            }
        }
        if (target == null) {
            throw new IOException("В старом паке не найдена категория для курсов.");
        }
        Category upgraded = target.withAdditionalGradeRange(12, 14);
        categories.set(targetIndex, upgraded);
        Map<Category, List<Question>> updatedQuestionSets = new LinkedHashMap<Category, List<Question>>();
        for (Map.Entry<Category, List<Question>> entry : questionSets.entrySet()) {
            updatedQuestionSets.put(entry.getKey() == target ? upgraded : entry.getKey(), entry.getValue());
        }
        questionSets.clear();
        questionSets.putAll(updatedQuestionSets);
    }

    private static QuestionPackData deserializeV5(DataInputStream input) throws IOException {
        byte[] remaining = new byte[input.available()];
        input.readFully(remaining);
        BitReader reader = new BitReader(remaining);

        int flags = reader.readBits(8);
        if ((flags & 0x3f) != 0) {
            throw new IOException("Пакет вопросов содержит неизвестные биты формата.");
        }
        boolean shuffleQuestions = (flags & 0x80) != 0;
        boolean shuffleAnswers = (flags & 0x40) != 0;

        int categoryCount = reader.readUleb128();
        if (categoryCount < 1 || categoryCount > 100) {
            throw new IOException("В пакете неверное число категорий.");
        }

        List<Category> categories = new ArrayList<Category>(categoryCount);
        Map<Category, List<Question>> questionSets = new LinkedHashMap<Category, List<Question>>();
        int offset = 0;
        for (int i = 0; i < categoryCount; i++) {
            String label = reader.readString();
            int minimumAge = reader.readUleb128();
            int maximumAge = reader.readUleb128();
            int rangeCount = reader.readUleb128();
            if (rangeCount < 0 || rangeCount > 14) {
                throw new IOException("В пакете указано неверное число диапазонов классов.");
            }
            List<GradeRange> ranges = new ArrayList<GradeRange>(rangeCount);
            for (int range = 0; range < rangeCount; range++) {
                ranges.add(new GradeRange(reader.readUleb128(), reader.readUleb128()));
            }
            Category category = new Category(label, minimumAge, maximumAge, ranges);
            categories.add(category);

            int count = reader.readUleb128();
            if (count < 1 || count > MAX_QUESTIONS_PER_CATEGORY) {
                throw new IOException("В пакете отсутствует набор «" + category.label + "» или он поврежден.");
            }
            List<List<String>> questionChoices = new ArrayList<List<String>>(count);
            List<String> questionTexts = new ArrayList<String>(count);
            for (int question = 0; question < count; question++) {
                questionTexts.add(reader.readString());
                List<String> choices = Arrays.asList(
                        reader.readString(), reader.readString(), reader.readString());
                questionChoices.add(choices);
            }

            List<Question> questions = new ArrayList<Question>(count);
            for (int question = 0; question < count; question++) {
                int correctChoice = reader.readBits(2);
                if (correctChoice > 2) {
                    throw new IOException("Пакет содержит неверный номер правильного ответа.");
                }
                questions.add(new Question(offset + question + 1,
                        questionTexts.get(question), questionChoices.get(question), correctChoice));
            }
            reader.alignToByte();
            questionSets.put(category, questions);
            offset += count;
        }

        if (!reader.atEnd()) {
            throw new IOException("Пакет содержит лишние данные и не может быть загружен.");
        }
        Category.validateDefinitions(categories);
        return new QuestionPackData(categories, questionSets, shuffleQuestions, shuffleAnswers);
    }

    private static final class BitReader {
        private final byte[] bytes;
        private int byteIndex;
        private int bitIndex;

        BitReader(byte[] bytes) {
            this.bytes = bytes;
        }

        int readBits(int count) throws IOException {
            if (count < 1 || count > 31) {
                throw new IOException("Пакет содержит неверную ширину битового поля.");
            }
            int value = 0;
            for (int i = 0; i < count; i++) {
                if (byteIndex >= bytes.length) {
                    throw new IOException("Пакет вопросов обрезан или поврежден.");
                }
                value = (value << 1) | ((bytes[byteIndex] >>> (7 - bitIndex)) & 1);
                bitIndex++;
                if (bitIndex == 8) {
                    bitIndex = 0;
                    byteIndex++;
                }
            }
            return value;
        }

        int readUleb128() throws IOException {
            long value = 0;
            int shift = 0;
            for (int i = 0; i < 5; i++) {
                int part = readBits(8);
                value |= (long) (part & 0x7f) << shift;
                if ((part & 0x80) == 0) {
                    if (i > 0 && (part & 0x7f) == 0) {
                        throw new IOException("Пакет содержит неканоническое ULEB128-значение.");
                    }
                    if (value > Integer.MAX_VALUE) {
                        throw new IOException("Пакет содержит слишком большое целое число.");
                    }
                    return (int) value;
                }
                shift += 7;
            }
            throw new IOException("Пакет содержит некорректное ULEB128-значение.");
        }

        String readString() throws IOException {
            int length = readUleb128();
            if (length < 0 || length > MAX_TEXT_BYTES) {
                throw new IOException("Пакет содержит слишком длинный текст.");
            }
            byte[] text = new byte[length];
            for (int i = 0; i < length; i++) {
                text[i] = (byte) readBits(8);
            }
            return new String(text, StandardCharsets.UTF_8);
        }

        void alignToByte() throws IOException {
            if (bitIndex != 0) {
                int padding = 8 - bitIndex;
                if (readBits(padding) != 0) {
                    throw new IOException("Пакет содержит ненулевые биты выравнивания.");
                }
            }
        }

        boolean atEnd() {
            return byteIndex == bytes.length && bitIndex == 0;
        }
    }

    private static int readQuestionCount(DataInputStream input, Category category) throws IOException {
        int count = input.readInt();
        if (count < 1 || count > MAX_QUESTIONS_PER_CATEGORY) {
            throw new IOException("В пакете отсутствует набор «" + category.label + "» или он поврежден.");
        }
        return count;
    }

    private static List<Question> readQuestions(DataInputStream input, int count, int offset) throws IOException {
        List<Question> questions = new ArrayList<Question>(count);
        for (int i = 0; i < count; i++) {
            String text = readString(input);
            List<String> choices = Arrays.asList(readString(input), readString(input), readString(input));
            int correctChoice = input.readInt();
            if (correctChoice < 0 || correctChoice > 2) {
                throw new IOException("Пакет содержит неверный номер правильного ответа.");
            }
            questions.add(new Question(offset + i + 1, text, choices, correctChoice));
        }
        return questions;
    }

    private static String readString(DataInputStream input) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > MAX_TEXT_BYTES) {
            throw new IOException("Пакет содержит слишком длинный текст.");
        }
        byte[] bytes = new byte[length];
        input.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static byte[] crypt(int mode, byte[] input, char[] password, byte[] salt, byte[] nonce)
            throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, 128);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] keyBytes = factory.generateSecret(spec).getEncoded();
            javax.crypto.SecretKey key = new javax.crypto.spec.SecretKeySpec(keyBytes, "AES");
            Arrays.fill(keyBytes, (byte) 0);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(MAGIC);
            return cipher.doFinal(input);
        } finally {
            spec.clearPassword();
            Arrays.fill(password, '\0');
        }
    }

    static List<Question> parseSource(String text, int idOffset) throws IOException {
        List<String> lines = new ArrayList<String>();
        for (String line : text.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            if (!line.trim().isEmpty()) {
                lines.add(line.trim());
            }
        }
        if (isLegacyFormat(lines)) {
            return parseLegacySource(lines, idOffset);
        }
        if (lines.isEmpty() || lines.size() % 5 != 0) {
            throw new IOException(
                    "Неверный формат вопросов: на каждый вопрос нужны текст, 3 варианта и номер ответа (1-3).");
        }
        List<Question> result = new ArrayList<Question>();
        for (int i = 0; i < lines.size(); i += 5) {
            int correct = parseCorrectChoice(lines.get(i + 4), i / 5 + 1);
            for (int option = 1; option <= 3; option++) {
                if (lines.get(i + option).isEmpty()) {
                    throw new IOException("Вопрос " + (i / 5 + 1) + ": вариант ответа не может быть пустым.");
                }
            }
            result.add(new Question(idOffset + i / 5 + 1, lines.get(i),
                    Arrays.asList(lines.get(i + 1), lines.get(i + 2), lines.get(i + 3)), correct));
        }
        return result;
    }

    private static boolean isLegacyFormat(List<String> lines) {
        return lines.size() >= 2 && hasLegacyQuestionNumber(lines.get(0))
                && hasLegacyChoiceLabel(lines.get(1), 0);
    }

    private static boolean hasLegacyQuestionNumber(String line) {
        int period = line.indexOf('.');
        if (period < 1) {
            return false;
        }
        for (int i = 0; i < period; i++) {
            if (line.charAt(i) < '0' || line.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    private static List<Question> parseLegacySource(List<String> lines, int idOffset) throws IOException {
        if (lines.size() % 5 != 0) {
            throw new IOException("Неверный старый формат вопросов: на каждый вопрос нужны номер, "
                    + "текст, три варианта с метками «а)», «б)», «в)» и номер ответа (1-3).");
        }
        List<Question> result = new ArrayList<Question>();
        for (int i = 0; i < lines.size(); i += 5) {
            int questionNumber = i / 5 + 1;
            String questionLine = lines.get(i);
            if (!hasLegacyQuestionNumber(questionLine)) {
                throw new IOException("Старый формат: вопрос " + questionNumber
                        + " должен начинаться с номера и точки.");
            }
            String questionText = questionLine.substring(questionLine.indexOf('.') + 1).trim();
            if (questionText.isEmpty()) {
                throw new IOException("Старый формат: текст вопроса " + questionNumber + " не может быть пустым.");
            }

            List<String> choices = new ArrayList<String>(3);
            for (int option = 0; option < LEGACY_CHOICE_LABELS.length; option++) {
                String line = lines.get(i + option + 1);
                if (!hasLegacyChoiceLabel(line, option)) {
                    throw new IOException("Старый формат: вопрос " + questionNumber + ", вариант "
                            + (option + 1) + " должен начинаться с метки «"
                            + LEGACY_CHOICE_LABELS[option] + "».");
                }
                String choice = line.substring(LEGACY_CHOICE_LABELS[option].length()).trim();
                if (choice.endsWith(";") || choice.endsWith(".")) {
                    choice = choice.substring(0, choice.length() - 1).trim();
                }
                if (choice.isEmpty()) {
                    throw new IOException("Старый формат: вопрос " + questionNumber
                            + ", вариант ответа не может быть пустым.");
                }
                choices.add(choice);
            }
            int correct = parseCorrectChoice(lines.get(i + 4), questionNumber);
            result.add(new Question(idOffset + questionNumber, questionText, choices, correct));
        }
        return result;
    }

    private static boolean hasLegacyChoiceLabel(String line, int option) {
        return line.toLowerCase(java.util.Locale.ROOT).startsWith(LEGACY_CHOICE_LABELS[option]);
    }

    private static int parseCorrectChoice(String value, int questionNumber) throws IOException {
        int correct;
        try {
            correct = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IOException("Вопрос " + questionNumber
                    + ": номер правильного ответа должен быть 1, 2 или 3.");
        }
        if (correct < 1 || correct > 3) {
            throw new IOException("Вопрос " + questionNumber
                    + ": номер правильного ответа должен быть 1, 2 или 3.");
        }
        return correct - 1;
    }
}

final class Category {
    static final Category JUNIOR = new Category("Младшая", 0, 10, 1, 4);
    static final Category MIDDLE = new Category("Средняя", 11, 14, 5, 8);
    static final Category SENIOR = new Category("Старшая", 15, Integer.MAX_VALUE, 9, 14);
    private static final List<Category> LEGACY_CATEGORIES = Collections.unmodifiableList(
            Arrays.asList(JUNIOR, MIDDLE, SENIOR));
    private static final int MAX_CLASS = 14;

    final String label;
    final int minimumAge;
    final int maximumAge;
    final List<GradeRange> gradeRanges;

    Category(String label, int minimumAge, int maximumAge, int minimumGrade, int maximumGrade) {
        this(label, minimumAge, maximumAge, gradeRanges(minimumGrade, maximumGrade));
    }

    Category(String label, int minimumAge, int maximumAge, List<GradeRange> gradeRanges) {
        this.label = label;
        this.minimumAge = minimumAge;
        this.maximumAge = maximumAge;
        this.gradeRanges = Collections.unmodifiableList(new ArrayList<GradeRange>(gradeRanges));
    }

    static Category forParticipant(String grade, int birthYear, int currentYear) {
        return forParticipant(LEGACY_CATEGORIES, grade, birthYear, currentYear);
    }

    static Category forParticipant(List<Category> categories, String grade, int birthYear, int currentYear) {
        String value = grade == null ? "" : grade.trim();
        Category gradeCategory = findGradeCategory(categories, classNumberForSelection(value));
        if (gradeCategory != null) {
            return gradeCategory;
        }
        if (birthYear < 1 || birthYear > currentYear) {
            throw new IllegalArgumentException("Для выбора по возрасту укажите корректный год рождения.");
        }
        int age = currentYear - birthYear;
        for (Category category : categories) {
            if (age >= category.minimumAge && age <= category.maximumAge) {
                return category;
            }
        }
        throw new IllegalArgumentException("В паке нет категории для возраста " + age + " лет.");
    }

    static boolean requiresBirthYear(List<Category> categories, String grade) {
        String value = grade == null ? "" : grade.trim();
        return findGradeCategory(categories, classNumberForSelection(value)) == null;
    }

    private static List<GradeRange> gradeRanges(int minimum, int maximum) {
        return minimum == 0 && maximum == 0 ? Collections.<GradeRange>emptyList()
                : Collections.singletonList(new GradeRange(minimum, maximum));
    }

    private static int classNumberForSelection(String selection) {
        if ("1 курс".equals(selection)) {
            return 12;
        }
        if ("2 курс".equals(selection)) {
            return 13;
        }
        if ("3 курс".equals(selection)) {
            return 14;
        }
        try {
            int grade = Integer.parseInt(selection);
            return grade >= 1 && grade <= MAX_CLASS ? grade : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static Category findGradeCategory(List<Category> categories, int grade) {
        if (grade < 1) {
            return null;
        }
        for (Category category : categories) {
            for (GradeRange range : category.gradeRanges) {
                if (grade >= range.minimum && grade <= range.maximum) {
                    return category;
                }
            }
        }
        return null;
    }

    boolean hasGrade(int grade) {
        for (GradeRange range : gradeRanges) {
            if (grade >= range.minimum && grade <= range.maximum) {
                return true;
            }
        }
        return false;
    }

    Category withAdditionalGradeRange(int minimum, int maximum) {
        List<GradeRange> ranges = new ArrayList<GradeRange>(gradeRanges);
        ranges.add(new GradeRange(minimum, maximum));
        return new Category(label, minimumAge, maximumAge, ranges);
    }

    static List<Category> legacyCategories() {
        return LEGACY_CATEGORIES;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof Category)) {
            return false;
        }
        Category category = (Category) other;
        return minimumAge == category.minimumAge && maximumAge == category.maximumAge
                && gradeRanges.equals(category.gradeRanges)
                && label.equals(category.label);
    }

    @Override
    public int hashCode() {
        int result = label.hashCode();
        result = 31 * result + minimumAge;
        result = 31 * result + maximumAge;
        return 31 * result + gradeRanges.hashCode();
    }

    static void validateDefinitions(List<Category> categories) throws IOException {
        if (categories.isEmpty() || categories.size() > 100) {
            throw new IOException("Добавьте от 1 до 100 возрастных категорий.");
        }
        Set<String> names = new HashSet<String>();
        List<Category> sorted = new ArrayList<Category>(categories);
        Collections.sort(sorted, new Comparator<Category>() {
            @Override
            public int compare(Category left, Category right) {
                return Integer.compare(left.minimumAge, right.minimumAge);
            }
        });
        int previousMaximumAge = -1;
        for (int i = 0; i < sorted.size(); i++) {
            Category category = sorted.get(i);
            String normalizedName = category.label.trim().toLowerCase(Locale.ROOT);
            if (normalizedName.isEmpty() || !names.add(normalizedName)) {
                throw new IOException("Названия категорий должны быть заполнены и не должны повторяться.");
            }
            if (category.minimumAge < 0 || category.maximumAge < category.minimumAge
                    || (i > 0 && (previousMaximumAge == Integer.MAX_VALUE
                            || category.minimumAge != previousMaximumAge + 1))) {
                throw new IOException("Возрастные диапазоны не должны пересекаться или содержать пробелы.");
            }
            if (category.maximumAge == Integer.MAX_VALUE) {
                if (i != sorted.size() - 1) {
                    throw new IOException("Диапазон с открытым верхним возрастом должен быть последним.");
                }
            }
            previousMaximumAge = category.maximumAge;
            validateGradeRanges(category);
        }
        validateGradeCoverage(categories);
    }

    private static void validateGradeRanges(Category category) throws IOException {
        for (GradeRange range : category.gradeRanges) {
            if (range.minimum < 1 || range.maximum > MAX_CLASS || range.maximum < range.minimum) {
                throw new IOException("Некорректный диапазон классов в категории «" + category.label + "».");
            }
        }
    }

    private static void validateGradeCoverage(List<Category> categories) throws IOException {
        boolean[] assigned = new boolean[MAX_CLASS + 1];
        for (Category category : categories) {
            for (GradeRange range : category.gradeRanges) {
                for (int value = range.minimum; value <= range.maximum; value++) {
                    if (assigned[value]) {
                        throw new IOException("Диапазоны классов пересекаются (значение " + value + ").");
                    }
                    assigned[value] = true;
                }
            }
        }
        for (int value = 1; value <= MAX_CLASS; value++) {
            if (!assigned[value]) {
                throw new IOException("Не назначена категория для класса «" + value + "».");
            }
        }
    }
}

final class GradeRange {
    final int minimum;
    final int maximum;

    GradeRange(int minimum, int maximum) {
        this.minimum = minimum;
        this.maximum = maximum;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof GradeRange)) {
            return false;
        }
        GradeRange range = (GradeRange) other;
        return minimum == range.minimum && maximum == range.maximum;
    }

    @Override
    public int hashCode() {
        return 31 * minimum + maximum;
    }
}

final class QuestionPackData {
    final List<Category> categories;
    final Map<Category, List<Question>> questionSets;
    final boolean shuffleQuestions;
    final boolean shuffleAnswers;

    QuestionPackData(List<Category> categories, Map<Category, List<Question>> questionSets, boolean shuffleQuestions,
            boolean shuffleAnswers) {
        this.categories = Collections.unmodifiableList(new ArrayList<Category>(categories));
        this.questionSets = Collections.unmodifiableMap(new LinkedHashMap<Category, List<Question>>(questionSets));
        this.shuffleQuestions = shuffleQuestions;
        this.shuffleAnswers = shuffleAnswers;
    }
}

final class Question {
    final int id;
    final String text;
    final List<String> choices;
    final int correctChoice;

    Question(int id, String text, List<String> choices, int correctChoice) {
        this.id = id;
        this.text = text;
        this.choices = new ArrayList<String>(choices);
        this.correctChoice = correctChoice;
    }
}
