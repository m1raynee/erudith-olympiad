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
import java.util.LinkedHashMap;
import java.util.Collections;
import java.time.Instant;
import java.nio.ByteBuffer;

final class ResultReader {
    private static final byte[] MAGIC_V1 = "ERUDRES1".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] MAGIC_V2 = "ERUDRES2".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] VERIFIER = "V:ERUDITH_RESULTS_V1".getBytes(StandardCharsets.UTF_8);
    private static final int SALT_SIZE = 16;
    private static final int NONCE_SIZE = 12;
    private static final int TAG_SIZE = 16;
    private static final int ITERATIONS = 150000;
    private static final int MAX_RECORD_SIZE = 16 * 1024 * 1024;

    private final Map<String, List<List<String>>> tables = new HashMap<String, List<List<String>>>();
    private final QuestionPackData pack;

    ResultReader(Path file, char[] password) throws IOException {
        this(file, password, null);
    }

    ResultReader(Path file, char[] password, QuestionPackData pack) throws IOException {
        this.pack = pack;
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
            byte[] magic = new byte[8];
            input.readFully(magic);
            if (Arrays.equals(MAGIC_V2, magic)) {
                readStoreV2(input, password);
                return;
            }
            byte[] salt = new byte[SALT_SIZE];
            input.readFully(salt);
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

    private void readStoreV2(DataInputStream input, char[] password) throws IOException {
        try {
            byte[] salt = new byte[SALT_SIZE];
            input.readFully(salt);
            SecretKeySpec key = deriveKey(password, salt);
            byte[] metadata = readRecordV2(input, key);
            if (metadata == null || metadata.length < 1 || metadata[0] != (byte) 'M') {
                throw new IOException("Хранилище результатов v2 не начинается с метаданных.");
            }
            V2Metadata meta = decodeMetadata(metadata);
            if (pack == null) {
                throw new IOException("Для экспорта результатов v2 необходимо выбрать пакет questions.pack.");
            }
            byte[] hash = QuestionPack.canonicalHash(pack);
            if (!Arrays.equals(meta.packHash, hash)) {
                throw new IOException("Пакет questions.pack не соответствует хранилищу результатов.");
            }

            Map<Integer, ParticipantV2> participants = new LinkedHashMap<Integer, ParticipantV2>();
            Map<Integer, Integer> completed = new LinkedHashMap<Integer, Integer>();
            byte[] record;
            while ((record = readRecordV2(input, key)) != null) {
                if (record.length < 1)
                    throw new IOException("Повреждена запись результатов v2.");
                if (record[0] == (byte) 'P') {
                    ParticipantV2 participant = decodeParticipant(record, meta);
                    participants.put(participant.id, participant);
                    addParticipantRow(participant, meta);
                } else if (record[0] == (byte) 'B') {
                    decodeCompletion(record, meta, participants, completed);
                } else {
                    throw new IOException("Хранилище результатов v2 содержит неизвестный тип записи.");
                }
            }
        } catch (GeneralSecurityException e) {
            throw new IOException("Не удалось расшифровать хранилище v2: неверный пароль или поврежден файл.", e);
        } catch (EOFException e) {
            throw new IOException("Хранилище результатов v2 повреждено.", e);
        }
    }

    private V2Metadata decodeMetadata(byte[] record) throws IOException {
        BitReader reader = new BitReader(record);
        if (reader.readBits(8) != (byte) 'M')
            throw new IOException("Повреждены метаданные v2.");
        long dayStart = reader.readSigned64();
        int duration = reader.readUleb128();
        String department = reader.readString();
        byte[] hash = reader.readBytes(32);
        if (!reader.atEnd())
            throw new IOException("Метаданные v2 содержат лишние данные.");
        return new V2Metadata(dayStart, duration, department, hash);
    }

    private ParticipantV2 decodeParticipant(byte[] record, V2Metadata meta) throws IOException {
        BitReader reader = new BitReader(record);
        if (reader.readBits(8) != (byte) 'P')
            throw new IOException("Повреждена регистрация v2.");
        int id = reader.readUleb128();
        int registrationOffset = reader.readBits(17);
        reader.alignToByte();
        int gradeCode = reader.readBits(4);
        int birthYear = 0;
        String grade;
        if (gradeCode == 0) {
            int delta = reader.readBits(7);
            reader.alignToByte();
            int eventYear = java.time.Instant.ofEpochSecond(meta.dayStartEpochSeconds)
                    .atZone(java.time.ZoneId.systemDefault()).getYear();
            birthYear = eventYear - delta;
            grade = "Другое";
        } else if (gradeCode <= 11) {
            reader.alignToByte();
            grade = Integer.toString(gradeCode);
        } else if (gradeCode <= 14) {
            reader.alignToByte();
            grade = (gradeCode - 11) + " курс";
        } else {
            throw new IOException("Запись v2 содержит зарезервированный код класса.");
        }
        String name = reader.readString();
        String school = reader.readString();
        String leader = reader.readString();
        if (!reader.atEnd())
            throw new IOException("Регистрация v2 содержит лишние данные.");
        return new ParticipantV2(id, registrationOffset, name, school, grade, birthYear, leader);
    }

    private void addParticipantRow(ParticipantV2 participant, V2Metadata meta) throws IOException {
        Category category = Category.forParticipant(pack.categories, participant.grade,
                participant.birthYear, java.time.Instant.ofEpochSecond(meta.dayStartEpochSeconds)
                        .atZone(java.time.ZoneId.systemDefault()).getYear());
        participant.category = category.label;
        String registration = Instant.ofEpochSecond(meta.dayStartEpochSeconds + participant.registrationOffset)
                .toString();
        tables.get("participants.csv").add(Arrays.asList(
                Integer.toString(participant.id), registration, participant.name, participant.school,
                participant.grade, participant.birthYear == 0 ? "" : Integer.toString(participant.birthYear),
                participant.leader, meta.department, participant.category));
    }

    private void decodeCompletion(byte[] record, V2Metadata meta,
            Map<Integer, ParticipantV2> participants, Map<Integer, Integer> completed) throws IOException {
        BitReader reader = new BitReader(record);
        if (reader.readBits(8) != (byte) 'B')
            throw new IOException("Повреждено завершение v2.");
        int participantId = reader.readUleb128();
        ParticipantV2 participant = participants.get(participantId);
        if (participant == null)
            throw new IOException("Завершение ссылается на неизвестного участника.");
        if (completed.put(participantId, 1) != null)
            throw new IOException("Участник завершил тест несколько раз.");
        int testStartOffset = reader.readBits(17);
        reader.alignToByte();
        Category category = pack.categories.stream()
                .filter(candidate -> candidate.label.equals(participant.category))
                .findFirst().orElseThrow(() -> new IOException("Не найдена категория участника."));
        List<Question> questions = pack.questionSets.get(category);
        int[] slots = new int[questions.size()];
        for (int i = 0; i < slots.length; i++) {
            slots[i] = reader.readBits(2);
            if (slots[i] > 2)
                throw new IOException("Ответ содержит зарезервированный слот.");
        }
        reader.alignToByte();
        int w = 0;
        long threshold = 1;
        while (threshold <= meta.durationSeconds) {
            threshold <<= 1;
            w++;
        }
        long[] offsets = new long[slots.length];
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] != 0) {
                offsets[i] = reader.readBits(w);
                if (offsets[i] > meta.durationSeconds)
                    throw new IOException("Время ответа вне лимита.");
            }
        }
        reader.alignToByte();
        int testEndOffset = reader.readBits(17);
        reader.alignToByte();
        if (!reader.atEnd())
            throw new IOException("Запись завершения v2 содержит лишние данные.");

        boolean timedOut = testEndOffset - testStartOffset == meta.durationSeconds;
        int score = 0;
        int answered = 0;
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] != 0) {
                answered++;
                if (slots[i] - 1 == questions.get(i).correctChoice)
                    score++;
            }
        }

        List<Integer> answeredSlots = new ArrayList<Integer>();
        for (int i = 0; i < slots.length; i++)
            if (slots[i] != 0)
                answeredSlots.add(i);
        Collections.sort(answeredSlots, (left, right) -> {
            int byTime = Long.compare(offsets[left], offsets[right]);
            return byTime != 0 ? byTime : Integer.compare(left, right);
        });
        Map<Integer, Long> elapsedBySlot = new HashMap<Integer, Long>();
        long previous = 0;
        for (int i = 0; i < answeredSlots.size(); i++) {
            int slot = answeredSlots.get(i);
            elapsedBySlot.put(slot, i == 0 ? offsets[slot] : offsets[slot] - previous);
            previous = offsets[slot];
        }
        for (int slot = 0; slot < slots.length; slot++) {
            if (slots[slot] != 0) {
                long answeredAt = meta.dayStartEpochSeconds + testStartOffset + offsets[slot];
                tables.get("answers.csv").add(Arrays.asList(
                        Integer.toString(participantId), Integer.toString(slot + 1),
                        Integer.toString(slots[slot]), Instant.ofEpochSecond(answeredAt).toString(),
                        Long.toString(elapsedBySlot.get(slot))));
            }
        }
        tables.get("completions.csv").add(Arrays.asList(
                Integer.toString(participantId),
                Instant.ofEpochSecond(meta.dayStartEpochSeconds + testEndOffset).toString(),
                Integer.toString(score), Integer.toString(answered), Boolean.toString(timedOut)));
    }

    private static byte[] readRecordV2(DataInputStream input, SecretKeySpec key)
            throws IOException, GeneralSecurityException {
        int length;
        try {
            length = input.readInt();
        } catch (EOFException e) {
            return null;
        }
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

    private static final class V2Metadata {
        final long dayStartEpochSeconds;
        final int durationSeconds;
        final String department;
        final byte[] packHash;

        V2Metadata(long dayStartEpochSeconds, int durationSeconds, String department, byte[] packHash) {
            this.dayStartEpochSeconds = dayStartEpochSeconds;
            this.durationSeconds = durationSeconds;
            this.department = department;
            this.packHash = packHash;
        }
    }

    private static final class ParticipantV2 {
        final int id;
        final int registrationOffset;
        final String name;
        final String school;
        final String grade;
        final int birthYear;
        final String leader;
        String category;

        ParticipantV2(int id, int registrationOffset, String name, String school, String grade,
                int birthYear, String leader) {
            this.id = id;
            this.registrationOffset = registrationOffset;
            this.name = name;
            this.school = school;
            this.grade = grade;
            this.birthYear = birthYear;
            this.leader = leader;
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
                if (byteIndex >= bytes.length)
                    throw new IOException("Запись результатов v2 обрезана.");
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
                    if (value > Integer.MAX_VALUE)
                        throw new IOException("Некорректное ULEB128-значение.");
                    return (int) value;
                }
                shift += 7;
            }
            throw new IOException("Некорректное ULEB128-значение.");
        }

        String readString() throws IOException {
            int length = readUleb128();
            if (length < 0 || length > 1000000)
                throw new IOException("Слишком длинная строка v2.");
            byte[] value = new byte[length];
            for (int i = 0; i < length; i++)
                value[i] = (byte) readBits(8);
            return new String(value, StandardCharsets.UTF_8);
        }

        byte[] readBytes(int length) throws IOException {
            byte[] value = new byte[length];
            for (int i = 0; i < length; i++)
                value[i] = (byte) readBits(8);
            return value;
        }

        void alignToByte() throws IOException {
            if (bitIndex != 0) {
                int padding = 8 - bitIndex;
                int paddingValue = readBits(padding);
                if (paddingValue != 0)
                    throw new IOException("Ненулевые биты выравнивания v2: "
                            + paddingValue + ", byte=" + byteIndex + ", bit=" + bitIndex);
            }
        }

        boolean atEnd() {
            return byteIndex == bytes.length && bitIndex == 0;
        }
    }
}
