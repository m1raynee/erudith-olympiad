package erudith;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

final class QuestionPack {
    private static final byte[] MAGIC = "ERUDITH2".getBytes(StandardCharsets.US_ASCII);
    private static final String[] LEGACY_CHOICE_LABELS = { "а)", "б)", "в)" };
    private static final int SALT_SIZE = 16;
    private static final int NONCE_SIZE = 12;
    private static final int ITERATIONS = 150000;
    private static final int PAYLOAD_VERSION = 1;
    private static final int MAX_QUESTIONS_PER_CATEGORY = 100000;
    private static final int MAX_TEXT_BYTES = 1000000;

    private QuestionPack() {
    }

    static Map<Category, List<Question>> decrypt(Path path, char[] password) throws Exception {
        byte[] file = Files.readAllBytes(path);
        if (file.length < MAGIC.length + SALT_SIZE + NONCE_SIZE + 16) {
            throw new IOException("Файл пакета вопросов поврежден или имеет неверный формат.");
        }
        ByteBuffer input = ByteBuffer.wrap(file);
        byte[] magic = new byte[MAGIC.length];
        input.get(magic);
        if (!Arrays.equals(MAGIC, magic)) {
            throw new IOException("Файл не является зашифрованным пакетом Erudith с тремя категориями.");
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

    private static Map<Category, List<Question>> deserialize(byte[] plaintext) throws IOException {
        DataInputStream input = new DataInputStream(new ByteArrayInputStream(plaintext));
        if (input.readInt() != PAYLOAD_VERSION) {
            throw new IOException("Версия содержимого пакета вопросов не поддерживается.");
        }
        EnumMap<Category, List<Question>> result = new EnumMap<Category, List<Question>>(Category.class);
        int offset = 0;
        for (Category category : Category.values()) {
            int count = input.readInt();
            if (count < 1 || count > MAX_QUESTIONS_PER_CATEGORY) {
                throw new IOException("В пакете отсутствует набор «" + category.label + "» или он поврежден.");
            }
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
            offset += count;
            result.put(category, questions);
        }
        if (input.available() != 0) {
            throw new IOException("Пакет содержит лишние данные и не может быть загружен.");
        }
        return result;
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

enum Category {
    JUNIOR("Младшая"),
    MIDDLE("Средняя"),
    SENIOR("Старшая");

    final String label;

    Category(String label) {
        this.label = label;
    }

    static Category forParticipant(String grade, int birthYear, int currentYear) {
        switch (grade == null ? "" : grade.trim()) {
            case "1":
            case "2":
            case "3":
            case "4":
                return JUNIOR;
            case "5":
            case "6":
            case "7":
            case "8":
                return MIDDLE;
            case "9":
            case "10":
            case "11":
            case "1 курс":
            case "2 курс":
            case "3 курс":
                return SENIOR;
            default:
                return forBirthYear(birthYear, currentYear);
        }
    }

    private static Category forBirthYear(int birthYear, int currentYear) {
        int age = currentYear - birthYear;
        if (age <= 10) {
            return JUNIOR;
        }
        if (age <= 14) {
            return MIDDLE;
        }
        return SENIOR;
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
