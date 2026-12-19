package erudith;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

final class QuestionPackBuilder {
    private static final byte[] MAGIC = "ERUDITH2".getBytes(StandardCharsets.US_ASCII);
    private static final int SALT_SIZE = 16;
    private static final int NONCE_SIZE = 12;
    private static final int ITERATIONS = 150000;
    private static final int PAYLOAD_VERSION = 1;

    private QuestionPackBuilder() {
    }

    static void encrypt(Path junior, Path middle, Path senior, Path target, char[] password) throws Exception {
        try {
            EnumMap<Category, Path> sourceFiles = new EnumMap<Category, Path>(Category.class);
            sourceFiles.put(Category.JUNIOR, junior);
            sourceFiles.put(Category.MIDDLE, middle);
            sourceFiles.put(Category.SENIOR, senior);
            byte[] plaintext = serializeSources(sourceFiles);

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
        EnumMap<Category, Path> sources = new EnumMap<Category, Path>(Category.class);
        sources.put(Category.JUNIOR, junior);
        sources.put(Category.MIDDLE, middle);
        sources.put(Category.SENIOR, senior);
        EnumMap<Category, Integer> counts = new EnumMap<Category, Integer>(Category.class);
        int offset = 0;
        for (Category category : Category.values()) {
            List<Question> questions = parseFile(sources.get(category), offset);
            if (questions.isEmpty()) {
                throw new IOException("Набор «" + category.label + "» не может быть пустым.");
            }
            counts.put(category, questions.size());
            offset += questions.size();
        }
        return counts;
    }

    private static byte[] serializeSources(Map<Category, Path> sources) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(PAYLOAD_VERSION);
        int offset = 0;
        for (Category category : Category.values()) {
            List<Question> questions = parseFile(sources.get(category), offset);
            if (questions.isEmpty()) {
                throw new IOException("Набор «" + category.label + "» не может быть пустым.");
            }
            output.writeInt(questions.size());
            for (Question question : questions) {
                writeString(output, question.text);
                for (String choice : question.choices) {
                    writeString(output, choice);
                }
                output.writeInt(question.correctChoice);
            }
            offset += questions.size();
        }
        output.flush();
        return bytes.toByteArray();
    }

    private static List<Question> parseFile(Path path, int offset) throws IOException {
        return QuestionPack.parseSource(new String(Files.readAllBytes(path), StandardCharsets.UTF_8), offset);
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        output.writeInt(bytes.length);
        output.write(bytes);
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
