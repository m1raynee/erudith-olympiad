package erudith;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class ResultReader {
    private static final byte[] MAGIC = "ERUDRES1".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] VERIFIER = "V:ERUDITH_RESULTS_V1".getBytes(StandardCharsets.UTF_8);
    private static final int SALT_SIZE = 16;
    private static final int NONCE_SIZE = 12;
    private static final int TAG_SIZE = 16;
    private static final int ITERATIONS = 150000;
    private static final int MAX_RECORD_SIZE = 16 * 1024 * 1024;

    private final Map<String, List<List<String>>> tables = new HashMap<String, List<List<String>>>();

    ResultReader(Path file, char[] password) throws IOException {
        for (String filename : new String[] { "participants.csv", "answers.csv", "completions.csv" }) {
            List<List<String>> rows = new ArrayList<List<String>>();
            rows.add(Arrays.asList(headerFor(filename)));
            tables.put(filename, rows);
        }
        readStore(file, password);
    }

    List<List<String>> read(String filename) {
        List<List<String>> rows = tables.get(filename);
        if (rows == null) {
            throw new IllegalArgumentException("Неизвестный тип результатов: " + filename);
        }
        return rows;
    }

    private void readStore(Path file, char[] password) throws IOException {
        try (DataInputStream input = new DataInputStream(Files.newInputStream(file))) {
            byte[] salt = readHeader(input);
            SecretKeySpec key = deriveKey(password, salt);
            byte[] record = readRecord(input, key);
            if (!Arrays.equals(VERIFIER, record)) {
                throw new IOException("Пароль не подходит к хранилищу результатов.");
            }
            while ((record = readRecord(input, key)) != null) {
                if (record.length < 1) {
                    throw new IOException("Повреждено зашифрованное хранилище результатов.");
                }
                String filename = filenameFor(record[0]);
                String line = new String(record, 1, record.length - 1, StandardCharsets.UTF_8);
                tables.get(filename).add(parseCsvLine(line));
            }
        } catch (GeneralSecurityException e) {
            throw new IOException("Не удалось расшифровать хранилище результатов: неверный пароль или файл поврежден.",
                    e);
        } catch (EOFException e) {
            throw new IOException("Зашифрованное хранилище результатов повреждено.", e);
        } finally {
            Arrays.fill(password, '\0');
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

    private static SecretKeySpec deriveKey(char[] password, byte[] salt) throws IOException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, 128);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] keyBytes = factory.generateSecret(spec).getEncoded();
            SecretKeySpec key = new SecretKeySpec(keyBytes, "AES");
            Arrays.fill(keyBytes, (byte) 0);
            return key;
        } catch (GeneralSecurityException e) {
            throw new IOException("Не удалось получить ключ расшифрования результатов.", e);
        } finally {
            spec.clearPassword();
        }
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

    private static String filenameFor(byte type) throws IOException {
        if (type == (byte) 'P') {
            return "participants.csv";
        }
        if (type == (byte) 'A') {
            return "answers.csv";
        }
        if (type == (byte) 'C') {
            return "completions.csv";
        }
        throw new IOException("Хранилище содержит неизвестный тип записи.");
    }

    private static String[] headerFor(String filename) {
        if ("participants.csv".equals(filename)) {
            return new String[] { "participant_id", "started_at", "full_name", "school", "class", "birth_year",
                    "leader", "department", "category" };
        }
        if ("answers.csv".equals(filename)) {
            return new String[] { "participant_id", "question_id", "selected_answer", "answered_at",
                    "elapsed_seconds" };
        }
        if ("completions.csv".equals(filename)) {
            return new String[] { "participant_id", "completed_at", "correct_answers", "answered_questions",
                    "timed_out" };
        }
        throw new IllegalArgumentException("Неизвестный тип результатов: " + filename);
    }
}
