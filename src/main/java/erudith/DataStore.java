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
    private static final byte[] MAGIC_V1 = "ERUDRES1".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] MAGIC_V2 = "ERUDRES2".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] VERIFIER = "V:ERUDITH_RESULTS_V1".getBytes(StandardCharsets.UTF_8);
    private static final int SALT_SIZE = 16;
    private static final int NONCE_SIZE = 12;
    private static final int TAG_SIZE = 16;
    private static final int ITERATIONS = 150000;
    private static final int MAX_RECORD_SIZE = 16 * 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Path file;
    private final SecretKeySpec key;
    private final QuestionPackData pack;
    private final String department;
    private final int durationSeconds;
    private final byte[] packHash;
    private final long dayStartEpochSeconds;
    private final boolean v2;
    private int nextParticipantId = 1;
    private final Map<String, TestAnswerState> testStates = new HashMap<String, TestAnswerState>();

    DataStore(Path directory, char[] password) throws IOException {
        this(directory, directory.resolve("results.enc"), password);
    }

    DataStore(Path directory, String stationName, char[] password) throws IOException {
        this(directory, directory.resolve(resultFileName(stationName)), password);
    }

    private DataStore(Path directory, Path file, char[] password) throws IOException {
        Files.createDirectories(directory);
        this.file = file;
        this.pack = null;
        this.department = null;
        this.durationSeconds = 0;
        this.packHash = null;
        this.dayStartEpochSeconds = 0;
        this.v2 = false;
        try {
            key = initialize(file, directory, password);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    DataStore(Path directory, String stationName, char[] password, QuestionPackData pack,
            String department, int durationSeconds) throws IOException {
        Files.createDirectories(directory);
        this.file = directory.resolve(resultFileName(stationName));
        this.pack = pack;
        this.department = department;
        this.durationSeconds = durationSeconds;
        this.packHash = QuestionPack.canonicalHash(pack);
        this.dayStartEpochSeconds = java.time.LocalDate.now()
                .atStartOfDay(java.time.ZoneId.systemDefault()).toEpochSecond();
        this.v2 = true;
        try {
            key = initializeV2(file, directory, password);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    static String resultFileName(String stationName) {
        String safeName = stationName == null ? ""
                : stationName.trim()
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
        if (v2) {
            participant.id = Integer.toString(nextParticipantId++);
            byte[] payload = encodeRegistration(participant);
            appendV2((byte) 'P', payload);
            return;
        }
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

    synchronized void beginTest(Participant participant, long startedAtMillis) {
        if (!v2) {
            return;
        }
        Category category = null;
        for (Category candidate : pack.categories) {
            if (candidate.label.equals(participant.category)) {
                category = candidate;
                break;
            }
        }
        int questionCount = category == null ? 0 : pack.questionSets.get(category).size();
        testStates.put(participant.id,
                new TestAnswerState(startedAtMillis, questionCount));
    }

    synchronized void saveAnswer(Participant participant, int originalSlot, int originalChoice,
            long answeredAtMillis) throws IOException {
        if (!v2) {
            throw new IOException("Метод записи ответа v2 недоступен для старого хранилища.");
        }
        if (originalChoice < 0 || originalChoice > 2) {
            throw new IOException("Номер выбранного варианта вне диапазона.");
        }
        TestAnswerState state = testStates.get(participant.id);
        if (state == null) {
            throw new IOException("Тест участника не был открыт.");
        }
        long offset = Math.floorDiv(answeredAtMillis - state.startedAtMillis, 1000L);
        if (offset < 0) {
            offset = 0;
        }
        state.answerSlots[originalSlot] = originalChoice + 1;
        state.answerOffsets[originalSlot] = offset;
    }

    synchronized void complete(Participant participant, int score, int answeredQuestions, boolean timedOut)
            throws IOException {
        if (v2) {
            TestAnswerState state = testStates.remove(participant.id);
            if (state == null) {
                throw new IOException("Тест участника не был открыт.");
            }
            long logicalEnd = state.startedAtMillis
                    + (timedOut ? durationSeconds * 1000L : System.currentTimeMillis() - state.startedAtMillis);
            byte[] payload = encodeCompletion(participant, state, logicalEnd, timedOut);
            appendV2((byte) 'B', payload);
            return;
        }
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

    private void appendV2(byte type, byte[] payload) throws IOException {
        byte[] record = payload;
        try (DataOutputStream output = new DataOutputStream(Files.newOutputStream(file, StandardOpenOption.APPEND))) {
            writeRecordV2(output, key, record);
        } catch (GeneralSecurityException e) {
            throw new IOException("Не удалось зашифровать запись результата v2.", e);
        }
    }

    private SecretKeySpec initializeV2(Path file, Path directory, char[] password) throws IOException {
        Files.createDirectories(directory);
        if (Files.exists(file)) {
            byte[] salt;
            try (DataInputStream input = new DataInputStream(Files.newInputStream(file))) {
                salt = readHeaderV2(input);
            } catch (EOFException e) {
                throw new IOException("Хранилище результатов v2 повреждено.", e);
            }
            SecretKeySpec key = deriveKey(password.clone(), salt);
            try (DataInputStream input = new DataInputStream(Files.newInputStream(file))) {
                readHeaderV2(input);
                byte[] metadata = readRecordV2(input, key);
                if (metadata == null || metadata.length < 1 || metadata[0] != (byte) 'M') {
                    throw new IOException("Хранилище результатов не содержит метаданные v2.");
                }
                verifyMetadata(metadata);
                validateRemainingRecordsV2(input);
                return key;
            } catch (GeneralSecurityException e) {
                throw new IOException("Неверный пароль или повреждено хранилище результатов v2.", e);
            } catch (EOFException e) {
                throw new IOException("Хранилище результатов v2 повреждено.", e);
            }
        }

        byte[] salt = new byte[SALT_SIZE];
        RANDOM.nextBytes(salt);
        SecretKeySpec key = deriveKey(password.clone(), salt);
        Path temporary = Files.createTempFile(directory, "results-", ".tmp");
        try {
            try (DataOutputStream output = new DataOutputStream(Files.newOutputStream(temporary))) {
                output.write(MAGIC_V2);
                output.write(salt);
                writeRecordV2(output, key, encodeMetadata());
            }
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, file);
            }
            return key;
        } catch (GeneralSecurityException e) {
            IOException failure = new IOException("Не удалось создать хранилище результатов v2.", e);
            deleteTemporary(temporary, failure);
            throw failure;
        } catch (IOException e) {
            deleteTemporary(temporary, e);
            throw e;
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
                output.write(MAGIC_V1);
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
        byte[] magic = new byte[MAGIC_V1.length];
        input.readFully(magic);
        if (!Arrays.equals(MAGIC_V1, magic)) {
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
        cipher.updateAAD(MAGIC_V1);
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
        cipher.updateAAD(MAGIC_V1);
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

    private byte[] encodeMetadata() throws IOException {
        BitWriter writer = new BitWriter();
        writer.writeBits((byte) 'M', 8);
        writer.writeSigned64(dayStartEpochSeconds);
        writer.writeUleb128(durationSeconds);
        writer.writeString(department == null ? "" : department);
        for (byte value : packHash) {
            writer.writeBits(value & 0xff, 8);
        }
        return writer.toByteArray();
    }

    private byte[] encodeRegistration(Participant participant) throws IOException {
        BitWriter writer = new BitWriter();
        writer.writeBits((byte) 'P', 8);
        writer.writeUleb128(Integer.parseInt(participant.id));
        long seconds = Math.floorDiv(System.currentTimeMillis() / 1000L - dayStartEpochSeconds, 1L);
        writer.writeBits((int) Math.max(0, Math.min(131071, seconds)), 17);
        writer.alignToByte();

        int gradeCode = gradeCode(participant.grade);
        writer.writeBits(gradeCode, 4);
        if (gradeCode == 0) {
            int eventYear = java.time.Year.now().getValue();
            int birthYear = participant.birthYear == null || participant.birthYear.isEmpty()
                    ? eventYear
                    : Integer.parseInt(participant.birthYear);
            writer.writeBits(Math.max(0, Math.min(127, eventYear - birthYear)), 7);
        }
        writer.alignToByte();
        writer.writeString(participant.name);
        writer.writeString(participant.school);
        writer.writeString(participant.leader);
        return writer.toByteArray();
    }

    private static int gradeCode(String grade) {
        if ("1 курс".equals(grade))
            return 12;
        if ("2 курс".equals(grade))
            return 13;
        if ("3 курс".equals(grade))
            return 14;
        try {
            int value = Integer.parseInt(grade);
            if (value >= 1 && value <= 11)
                return value;
        } catch (NumberFormatException ignored) {
        }
        return 0;
    }

    private byte[] encodeCompletion(Participant participant, TestAnswerState state,
            long logicalEndMillis, boolean timedOut) throws IOException {
        BitWriter writer = new BitWriter();
        writer.writeBits((byte) 'B', 8);
        writer.writeUleb128(Integer.parseInt(participant.id));
        long testStartOffset = Math.floorDiv(state.startedAtMillis / 1000L - dayStartEpochSeconds, 1L);
        writer.writeBits((int) Math.max(0, Math.min(131071, testStartOffset)), 17);
        writer.alignToByte();
        for (int slot : state.answerSlots) {
            writer.writeBits(slot == 0 ? 0 : slot, 2);
        }
        writer.alignToByte();

        int w = 0;
        long threshold = 1;
        while (threshold <= durationSeconds) {
            threshold <<= 1;
            w++;
        }
        for (int slot = 0; slot < state.answerSlots.length; slot++) {
            if (state.answerSlots[slot] != 0) {
                writer.writeBits((int) Math.min(state.answerOffsets[slot], durationSeconds), w);
            }
        }
        writer.alignToByte();

        long testEndOffset = timedOut
                ? testStartOffset + durationSeconds
                : Math.floorDiv(logicalEndMillis / 1000L - dayStartEpochSeconds, 1L);
        writer.writeBits((int) Math.max(0, Math.min(131071, testEndOffset)), 17);
        writer.alignToByte();
        return writer.toByteArray();
    }

    private void verifyMetadata(byte[] payload) throws IOException {
        BitReader reader = new BitReader(payload);
        if (reader.readBits(8) != (byte) 'M') {
            throw new IOException("Повреждена запись метаданных v2.");
        }
        if (reader.readSigned64() != dayStartEpochSeconds) {
            throw new IOException("Файл результатов относится к другому дню мероприятия.");
        }
        if (reader.readUleb128() != durationSeconds) {
            throw new IOException("Файл результатов относится к другой длительности теста.");
        }
        String storedDepartment = reader.readString();
        if (!department.equals(storedDepartment)
                || !Arrays.equals(packHash, reader.readBytes(32))) {
            throw new IOException("Файл результатов относится к другому подразделению или пакету.");
        }
        if (!reader.atEnd()) {
            throw new IOException("Запись метаданных v2 содержит лишние данные.");
        }
    }

    private static byte[] readHeaderV2(DataInputStream input) throws IOException {
        byte[] magic = new byte[MAGIC_V2.length];
        input.readFully(magic);
        if (!Arrays.equals(MAGIC_V2, magic)) {
            throw new IOException("Формат зашифрованного хранилища результатов v2 не распознан.");
        }
        byte[] salt = new byte[SALT_SIZE];
        input.readFully(salt);
        return salt;
    }

    private static void writeRecordV2(DataOutputStream output, SecretKeySpec key, byte[] plaintext)
            throws IOException, GeneralSecurityException {
        byte[] nonce = new byte[NONCE_SIZE];
        RANDOM.nextBytes(nonce);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(MAGIC_V2);
        byte[] encrypted = cipher.doFinal(plaintext);
        output.writeInt(nonce.length + encrypted.length);
        output.write(nonce);
        output.write(encrypted);
    }

    private static byte[] readRecordV2(DataInputStream input, SecretKeySpec key)
            throws IOException, GeneralSecurityException {
        int length = input.readInt();
        if (length < NONCE_SIZE + TAG_SIZE || length > MAX_RECORD_SIZE) {
            throw new IOException("Длина зашифрованной записи v2 некорректна.");
        }
        byte[] record = new byte[length];
        input.readFully(record);
        byte[] nonce = Arrays.copyOfRange(record, 0, NONCE_SIZE);
        byte[] encrypted = Arrays.copyOfRange(record, NONCE_SIZE, record.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(MAGIC_V2);
        return cipher.doFinal(encrypted);
    }

    private static void validateRemainingRecordsV2(DataInputStream input) throws IOException {
        while (input.available() > 0) {
            int length = input.readInt();
            if (length < NONCE_SIZE + TAG_SIZE || length > MAX_RECORD_SIZE) {
                throw new IOException("Длина зашифрованной записи v2 некорректна.");
            }
            long skipped = input.skip(length);
            if (skipped != length) {
                throw new IOException("Зашифрованная запись v2 оборвана.");
            }
        }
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

    private static final class TestAnswerState {
        final long startedAtMillis;
        final int[] answerSlots;
        final long[] answerOffsets;

        TestAnswerState(long startedAtMillis, int questionCount) {
            this.startedAtMillis = startedAtMillis;
            this.answerSlots = new int[questionCount];
            this.answerOffsets = new long[questionCount];
        }
    }

    private static final class BitWriter {
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        private int currentByte;
        private int usedBits;

        void writeBits(int value, int count) {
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

        void writeSigned64(long value) {
            for (int shift = 56; shift >= 0; shift -= 8) {
                output.write((int) (value >>> shift));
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

        void writeString(String value) {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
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

    private static final class BitReader {
        private final byte[] bytes;
        private int byteIndex;
        private int bitIndex;

        BitReader(byte[] bytes) {
            this.bytes = bytes;
        }

        int readBits(int count) throws IOException {
            int value = 0;
            for (int i = 0; i < count; i++) {
                if (byteIndex >= bytes.length) {
                    throw new IOException("Запись результатов v2 обрезана.");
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

        long readSigned64() throws IOException {
            long value = 0;
            for (int i = 0; i < 8; i++) {
                value = (value << 8) | (readBits(8) & 0xffL);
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
                    if (value > Integer.MAX_VALUE) {
                        throw new IOException("Запись содержит слишком большое ULEB128-значение.");
                    }
                    return (int) value;
                }
                shift += 7;
            }
            throw new IOException("Запись содержит некорректное ULEB128-значение.");
        }

        String readString() throws IOException {
            int length = readUleb128();
            if (length < 0 || length > 1000000) {
                throw new IOException("Запись содержит слишком длинную строку.");
            }
            byte[] value = new byte[length];
            for (int i = 0; i < length; i++) {
                value[i] = (byte) readBits(8);
            }
            return new String(value, StandardCharsets.UTF_8);
        }

        byte[] readBytes(int length) throws IOException {
            byte[] value = new byte[length];
            for (int i = 0; i < length; i++) {
                value[i] = (byte) readBits(8);
            }
            return value;
        }

        boolean atEnd() {
            return byteIndex == bytes.length && bitIndex == 0;
        }
    }

}

final class Participant {
    String id = UUID.randomUUID().toString();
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
