package erudith;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;

final class DataStore {
    private static final byte[] MAGIC = "ERUDRES1".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] VERIFIER = "V:ERUDITH_RESULTS_V1".getBytes(StandardCharsets.UTF_8);
    private static final int SALT_SIZE = 16;
    private static final int NONCE_SIZE = 12;
    private static final int TAG_SIZE = 16;
    private static final int ITERATIONS = 150000;
    private static final int MAX_RECORD_SIZE = 16 * 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Path file;
    private final SecretKeySpec key;

    DataStore(Path directory, char[] password) throws IOException {
        this(directory, directory.resolve("results.enc"), password);
    }

    DataStore(Path directory, String stationName, char[] password) throws IOException {
        this(directory, directory.resolve(resultFileName(stationName)), password);
    }

    private DataStore(Path directory, Path file, char[] password) throws IOException {
        Files.createDirectories(directory);
        this.file = file;
        try {
            key = initialize(file, directory, password);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    static String resultFileName(String stationName) {
        String safeName = stationName == null ? "" : stationName.trim()
                .replaceAll("[^\\p{L}\\p{N}_-]+", "_")
                .replaceAll("^[_-]+|[_-]+$", "");
        if (safeName.length() > 64) {
            safeName = safeName.substring(0, 64);
        }
        if (safeName.isEmpty()) {
            safeName = UUID.randomUUID().toString().replace("-", "");
        }
        return "results_" + safeName + ".enc";
    }

    synchronized void register(Participant participant) throws IOException {
        append("participants.csv", new String[] {
                participant.id, Instant.now().toString(), participant.name, participant.school,
                participant.grade, participant.birthYear, participant.leader, participant.department,
                participant.category
        });
    }

    synchronized void saveAnswer(Participant participant, Question question, int selectedAnswer,
            long elapsedSeconds) throws IOException {
        if (selectedAnswer < 1 || selectedAnswer > 3) {
            throw new IllegalArgumentException("Номер выбранного ответа должен быть от 1 до 3.");
        }
        append("answers.csv", new String[] {
                participant.id, Integer.toString(question.id), Integer.toString(selectedAnswer),
                Instant.now().toString(), Long.toString(elapsedSeconds)
        });
    }

    synchronized void complete(Participant participant, int score, int answeredQuestions, boolean timedOut)
            throws IOException {
        append("completions.csv", new String[] {
                participant.id, Instant.now().toString(), Integer.toString(score),
                Integer.toString(answeredQuestions), Boolean.toString(timedOut)
        });
    }

    private void append(String filename, String[] values) throws IOException {
        byte type = typeFor(filename);
        byte[] csv = csvRow(values).getBytes(StandardCharsets.UTF_8);
        byte[] record = new byte[csv.length + 1];
        record[0] = type;
        System.arraycopy(csv, 0, record, 1, csv.length);
        try (DataOutputStream output = new DataOutputStream(Files.newOutputStream(file, StandardOpenOption.APPEND))) {
            writeRecord(output, key, record);
        } catch (GeneralSecurityException e) {
            throw new IOException("Не удалось зашифровать запись результата.", e);
        }
    }

    private static SecretKeySpec initialize(Path file, Path directory, char[] password) throws IOException {
        if (Files.exists(file)) {
            byte[] salt;
            try (DataInputStream input = new DataInputStream(Files.newInputStream(file))) {
                salt = readHeader(input);
            } catch (EOFException e) {
                throw new IOException("Хранилище результатов повреждено.", e);
            }
            SecretKeySpec key = deriveKey(password, salt);
            verifyStore(file, salt, key);
            return key;
        }

        byte[] salt = new byte[SALT_SIZE];
        RANDOM.nextBytes(salt);
        SecretKeySpec key = deriveKey(password, salt);
        Path temporary = Files.createTempFile(directory, "results-", ".tmp");
        try {
            try (DataOutputStream output = new DataOutputStream(Files.newOutputStream(temporary))) {
                output.write(MAGIC);
                output.write(salt);
                writeRecord(output, key, VERIFIER);
            }
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, file);
            }
            verifyStore(file, salt, key);
            return key;
        } catch (GeneralSecurityException e) {
            IOException failure = new IOException("Не удалось создать зашифрованное хранилище результатов.", e);
            deleteTemporary(temporary, failure);
            throw failure;
        } catch (IOException e) {
            deleteTemporary(temporary, e);
            throw e;
        }
    }

    private static void verifyStore(Path file, byte[] expectedSalt, SecretKeySpec key) throws IOException {
        try (DataInputStream input = new DataInputStream(Files.newInputStream(file))) {
            byte[] salt = readHeader(input);
            if (!Arrays.equals(expectedSalt, salt)) {
                throw new IOException("Соль хранилища результатов изменилась.");
            }
            if (!Arrays.equals(VERIFIER, readRecord(input, key))) {
                throw new IOException("Неверный пароль хранилища результатов.");
            }
            validateRemainingRecords(input);
        } catch (GeneralSecurityException e) {
            throw new IOException("Неверный пароль или повреждено хранилище результатов.", e);
        } catch (EOFException e) {
            throw new IOException("Хранилище результатов повреждено.", e);
        }
    }

    private static void deleteTemporary(Path temporary, IOException failure) {
        try {
            Files.deleteIfExists(temporary);
        } catch (IOException cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
    }

    private static byte[] readHeader(DataInputStream input) throws IOException {
        byte[] magic = new byte[MAGIC.length];
        input.readFully(magic);
        if (!Arrays.equals(MAGIC, magic)) {
            throw new IOException("Формат зашифрованного хранилища результатов не распознан.");
        }
        byte[] salt = new byte[SALT_SIZE];
        input.readFully(salt);
        return salt;
    }

    private static void writeRecord(DataOutputStream output, SecretKeySpec key, byte[] plaintext)
            throws IOException, GeneralSecurityException {
        byte[] nonce = new byte[NONCE_SIZE];
        RANDOM.nextBytes(nonce);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(MAGIC);
        byte[] encrypted = cipher.doFinal(plaintext);
        output.writeInt(nonce.length + encrypted.length);
        output.write(nonce);
        output.write(encrypted);
    }

    private static byte[] readRecord(DataInputStream input, SecretKeySpec key)
            throws IOException, GeneralSecurityException {
        int first = input.read();
        if (first < 0) {
            return null;
        }
        byte[] remainingLength = new byte[3];
        input.readFully(remainingLength);
        int length = (first << 24) | ((remainingLength[0] & 0xff) << 16)
                | ((remainingLength[1] & 0xff) << 8) | (remainingLength[2] & 0xff);
        if (length < NONCE_SIZE + TAG_SIZE || length > MAX_RECORD_SIZE) {
            throw new IOException("Длина зашифрованной записи некорректна.");
        }
        byte[] record = new byte[length];
        input.readFully(record);
        byte[] nonce = Arrays.copyOfRange(record, 0, NONCE_SIZE);
        byte[] encrypted = Arrays.copyOfRange(record, NONCE_SIZE, record.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(MAGIC);
        return cipher.doFinal(encrypted);
    }

    private static void validateRemainingRecords(DataInputStream input) throws IOException {
        while (true) {
            int first = input.read();
            if (first < 0) {
                return;
            }
            byte[] remainingLength = new byte[3];
            input.readFully(remainingLength);
            int length = (first << 24) | ((remainingLength[0] & 0xff) << 16)
                    | ((remainingLength[1] & 0xff) << 8) | (remainingLength[2] & 0xff);
            if (length < NONCE_SIZE + TAG_SIZE || length > MAX_RECORD_SIZE) {
                throw new IOException("Длина зашифрованной записи некорректна.");
            }
            int remaining = length;
            while (remaining > 0) {
                int skipped = input.skipBytes(remaining);
                if (skipped <= 0) {
                    throw new EOFException("Зашифрованная запись оборвана.");
                }
                remaining -= skipped;
            }
        }
    }

    private static SecretKeySpec deriveKey(char[] password, byte[] salt) throws IOException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, 128);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] keyBytes = factory.generateSecret(spec).getEncoded();
            SecretKeySpec key = new SecretKeySpec(keyBytes, "AES");
            Arrays.fill(keyBytes, (byte) 0);
            return key;
        } catch (GeneralSecurityException e) {
            throw new IOException("Не удалось получить ключ шифрования результатов.", e);
        } finally {
            spec.clearPassword();
            Arrays.fill(password, '\0');
        }
    }

    private static String csvRow(String[] values) throws IOException {
        StringWriter writer = new StringWriter();
        writeCsvRow(writer, values);
        return writer.toString().trim();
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

    private static byte typeFor(String filename) {
        if ("participants.csv".equals(filename)) {
            return (byte) 'P';
        }
        if ("answers.csv".equals(filename)) {
            return (byte) 'A';
        }
        if ("completions.csv".equals(filename)) {
            return (byte) 'C';
        }
        throw new IllegalArgumentException("Неизвестный тип результатов: " + filename);
    }

}

final class Participant {
    final String id = UUID.randomUUID().toString();
    final String name;
    final String school;
    final String grade;
    final String birthYear;
    final String leader;
    final String department;
    final String category;

    Participant(String name, String school, String grade, String birthYear, String leader, String department,
            String category) {
        this.name = name;
        this.school = school;
        this.grade = grade;
        this.birthYear = birthYear;
        this.leader = leader;
        this.department = department;
        this.category = category;
    }
}
