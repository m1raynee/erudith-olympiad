package erudith;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class QuestionPackBuilder {
    private static final byte[] MAGIC = "ERUDITH2".getBytes(StandardCharsets.US_ASCII);
    private static final int SALT_SIZE = 16;
    private static final int NONCE_SIZE = 12;
    private static final int ITERATIONS = 150000;
    private static final int PAYLOAD_VERSION = 5;

    private QuestionPackBuilder() {
    }

    static void encrypt(Path junior, Path middle, Path senior, Path target, char[] password) throws Exception {
        List<CategorySource> sources = new ArrayList<CategorySource>();
        List<Category> categories = Category.legacyCategories();
        sources.add(new CategorySource(categories.get(0), junior));
        sources.add(new CategorySource(categories.get(1), middle));
        sources.add(new CategorySource(categories.get(2), senior));
        encrypt(sources, target, true, true, password);
    }

    static void encrypt(List<CategorySource> sources, Path target, boolean shuffleQuestions, boolean shuffleAnswers,
            char[] password) throws Exception {
        try {
            byte[] plaintext = serializeSources(sources, shuffleQuestions, shuffleAnswers);

            byte[] salt = new byte[SALT_SIZE];
            byte[] nonce = new byte[NONCE_SIZE];
            SecureRandom random = new SecureRandom();
            random.nextBytes(salt);
            random.nextBytes(nonce);
            byte[] encrypted = crypt(plaintext, password, salt, nonce);
            ByteBuffer output = ByteBuffer.allocate(MAGIC.length + salt.length + nonce.length + encrypted.length);
            output.put(MAGIC).put(salt).put(nonce).put(encrypted);
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(target, output.array());
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    static Map<Category, Integer> validateSources(Path junior, Path middle, Path senior) throws IOException {
        List<CategorySource> sources = new ArrayList<CategorySource>();
        List<Category> categories = Category.legacyCategories();
        sources.add(new CategorySource(categories.get(0), junior));
        sources.add(new CategorySource(categories.get(1), middle));
        sources.add(new CategorySource(categories.get(2), senior));
        return validateSources(sources);
    }

    static Map<Category, Integer> validateSources(List<CategorySource> sources) throws IOException {
        List<Category> categories = categoriesFrom(sources);
        Category.validateDefinitions(categories);
        Map<Category, Integer> counts = new LinkedHashMap<Category, Integer>();
        int offset = 0;
        for (CategorySource source : sources) {
            List<Question> questions = parseFile(source.path, offset);
            if (questions.isEmpty()) {
                throw new IOException("Набор «" + source.category.label + "» не может быть пустым.");
            }
            counts.put(source.category, questions.size());
            offset += questions.size();
        }
        return counts;
    }

    private static byte[] serializeSources(List<CategorySource> sources, boolean shuffleQuestions,
            boolean shuffleAnswers) throws IOException {
        validateSources(sources);
        BitWriter output = new BitWriter();
        output.writeInt32(PAYLOAD_VERSION);
        int flags = (shuffleQuestions ? 0x80 : 0) | (shuffleAnswers ? 0x40 : 0);
        output.writeBits(flags, 8);
        output.writeUleb128(sources.size());
        int offset = 0;
        for (CategorySource source : sources) {
            Category category = source.category;
            output.writeString(category.label);
            output.writeUleb128(category.minimumAge);
            output.writeUleb128(category.maximumAge == Integer.MAX_VALUE
                    ? Integer.MAX_VALUE
                    : category.maximumAge);
            output.writeUleb128(category.gradeRanges.size());
            for (GradeRange range : category.gradeRanges) {
                output.writeUleb128(range.minimum);
                output.writeUleb128(range.maximum);
            }
            List<Question> questions = parseFile(source.path, offset);
            if (questions.isEmpty()) {
                throw new IOException("Набор «" + category.label + "» не может быть пустым.");
            }
            output.writeUleb128(questions.size());
            for (Question question : questions) {
                output.writeString(question.text);
                for (String choice : question.choices) {
                    output.writeString(choice);
                }
            }
            for (Question question : questions) {
                output.writeBits(question.correctChoice, 2);
            }
            output.alignToByte();
            offset += questions.size();
        }
        return output.toByteArray();
    }

    private static List<Category> categoriesFrom(List<CategorySource> sources) throws IOException {
        List<Category> categories = new ArrayList<Category>(sources.size());
        for (CategorySource source : sources) {
            if (source == null || source.category == null || source.path == null) {
                throw new IOException("Для каждой категории укажите набор вопросов.");
            }
            categories.add(source.category);
        }
        return categories;
    }

    private static List<Question> parseFile(Path path, int offset) throws IOException {
        return QuestionPack.parseSource(new String(Files.readAllBytes(path), StandardCharsets.UTF_8), offset);
    }

    static final class CategorySource {
        final Category category;
        final Path path;

        CategorySource(Category category, Path path) {
            this.category = category;
            this.path = path;
        }
    }

    private static final class BitWriter {
        private final java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        private int currentByte;
        private int usedBits;

        void writeInt32(int value) {
            output.write((value >>> 24) & 0xff);
            output.write((value >>> 16) & 0xff);
            output.write((value >>> 8) & 0xff);
            output.write(value & 0xff);
        }

        void writeBits(int value, int count) {
            if (count < 1 || count > 31) {
                throw new IllegalArgumentException("Invalid bit field width.");
            }
            for (int bit = count - 1; bit >= 0; bit--) {
                currentByte = (currentByte << 1) | ((value >>> bit) & 1);
                usedBits++;
                if (usedBits == 8) {
                    output.write(currentByte);
                    currentByte = 0;
                    usedBits = 0;
                }
            }
        }

        void writeUleb128(int value) {
            long unsigned = value & 0xffffffffL;
            do {
                int part = (int) (unsigned & 0x7f);
                unsigned >>>= 7;
                writeBits(part | (unsigned == 0 ? 0 : 0x80), 8);
            } while (unsigned != 0);
        }

        void writeString(String value) throws IOException {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 1000000) {
                throw new IOException("Текст вопроса или категории слишком длинный.");
            }
            writeUleb128(bytes.length);
            for (byte valueByte : bytes) {
                writeBits(valueByte & 0xff, 8);
            }
        }

        void alignToByte() {
            if (usedBits != 0) {
                writeBits(0, 8 - usedBits);
            }
        }

        byte[] toByteArray() {
            alignToByte();
            return output.toByteArray();
        }
    }

    private static byte[] crypt(byte[] input, char[] password, byte[] salt, byte[] nonce)
            throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, 128);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] keyBytes = factory.generateSecret(spec).getEncoded();
            SecretKeySpec key = new SecretKeySpec(keyBytes, "AES");
            Arrays.fill(keyBytes, (byte) 0);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(MAGIC);
            return cipher.doFinal(input);
        } finally {
            spec.clearPassword();
            Arrays.fill(password, '\0');
        }
    }
}
