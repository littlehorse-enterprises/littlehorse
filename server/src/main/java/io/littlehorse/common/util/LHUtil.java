package io.littlehorse.common.util;

import static com.google.protobuf.util.Timestamps.fromMillis;

import com.cronutils.model.Cron;
import com.cronutils.model.CronType;
import com.cronutils.model.definition.CronDefinitionBuilder;
import com.cronutils.model.time.ExecutionTime;
import com.cronutils.parser.CronParser;
import com.google.common.hash.Hashing;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.ToNumberPolicy;
import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.littlehorse.common.LHSerializable;
import io.littlehorse.common.Storeable;
import io.littlehorse.common.exceptions.LHVarSubError;
import io.littlehorse.sdk.common.proto.Comparator;
import io.littlehorse.sdk.common.proto.MetricsWindowLength;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

@Slf4j
public class LHUtil {

    public static final Gson LH_GSON = new GsonBuilder()
            .setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE)
            .serializeNulls()
            .create();

    public static Timestamp fromDate(Date date) {
        if (date == null) return null;
        return fromMillis(date.getTime());
    }

    public static Date fromProtoTs(Timestamp proto) {
        if (proto == null) return null;
        Date out = Date.from(Instant.ofEpochSecond(proto.getSeconds(), proto.getNanos()));

        if (out.getTime() == 0) {
            out = new Date();
        }

        return out;
    }

    public static Optional<Timestamp> timestampFromString(String stringDate) {
        if (stringDate == null) return Optional.empty();
        try {
            Instant instant = Instant.parse(stringDate);
            return Optional.of(fromDate(Date.from(instant)));
        } catch (DateTimeParseException exn) {
            return Optional.empty();
        }
    }

    public static StatusRuntimeException toGrpcError(Throwable exn) {
        return new StatusRuntimeException(
                Status.INTERNAL.withCause(exn).withDescription("Unexpected internal failure: " + exn.getMessage()));
    }

    public static String generateGuid() {
        return UUID.randomUUID().toString().replaceAll("-", "");
    }

    public static int checkedInt(Long value) throws LHVarSubError {
        if (value == null) {
            throw new LHVarSubError(null, "Cannot convert null to int");
        }
        try {
            return Math.toIntExact(value);
        } catch (ArithmeticException ex) {
            throw new LHVarSubError(ex, "Integer out of range: " + value);
        }
    }

    /**
     * To index values to enable search in LittleHorse, we use a key-value mechanism where the value that we
     * are searching for is stored in the key, enabling us to use Prefix Scans over all keys that have
     * that value in them. The value is just a pointer back to the original object.
     *
     * RocksDB runs into problems with long keys (i.e. more than 1KB) because it messes up with the block
     * cache (I think that's what it's called)? Additionally, the comparator when doing lookups needs to read
     * every element of the key, so having long keys means more work during read/write operations.
     *
     * In order to limit key length, when tagging a String value, we now truncate it to 64 characters (which
     * will allow us to do a prefix scan on small prefixes in the future) and hash the rest with a cryptographically
     * secure hash function (which allows us to retain the exact match search).
     * @param stringToIndex string to index
     * @return a LH DB-safe indexable representation.
     */
    public static String toLHDbSearchFormat(String stringToIndex) {
        if (stringToIndex.length() <= 64) return stringToIndex;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(stringToIndex.getBytes());
            stringToIndex.hashCode();

            // Convert byte array to hexadecimal representation
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }

            return stringToIndex.substring(0, 64) + hexString.toString().substring(0, 16);
        } catch (NoSuchAlgorithmException impossible) {
            // Handle the exception (e.g., log or throw a custom exception)
            throw new IllegalStateException("Not possible", impossible);
        }
    }

    public static String toLhDbFormat(Date date) {
        return date == null ? "null" : String.valueOf(date.getTime());
    }

    public static String toLhDbFormat(Timestamp timestamp) {
        return timestamp == null
                ? "null"
                : String.valueOf(timestamp.getSeconds() * 1000 + timestamp.getNanos() / 1_000_000);
    }

    public static Date getWindowStart(Date time, MetricsWindowLength type) {
        long windowLength = getWindowLengthMillis(type);
        return new Date((time.getTime() / windowLength) * windowLength);
    }

    public static long getWindowLengthMillis(MetricsWindowLength type) {
        switch (type) {
            case MINUTES_5:
                return 1000 * 60 * 5;
            case HOURS_2:
                return 1000 * 60 * 60 * 2;
            case DAYS_1:
                return 1000 * 60 * 60 * 24;
            default:
                throw new RuntimeException("Invalid window!");
        }
    }

    public static String toLHDbVersionFormat(int version) {
        return String.format("%05d", version);
    }

    public static String toLhDbFormat(Long val) {
        return val == null ? "null" : String.format("%012d", val);
    }

    public static String toLhDbFormat(Boolean val) {
        return val == null ? "null" : val.toString();
    }

    /** @precondition every input string is a valid LHName. */
    public static String getCompositeId(String... components) {
        return String.join("/", components);
    }

    public static boolean isValidLHName(String name) {
        return name.matches("[A-Za-z0-9]([-A-Za-z0-9]*[A-Za-z0-9])?");
    }

    public static String digestify(String str) {
        return fullDigestify(str).substring(0, 8);
    }

    public static String fullDigestify(String str) {
        return Hashing.sha256()
                .hashString(str, StandardCharsets.UTF_8)
                .toString()
                .substring(0, 18);
    }

    @SuppressWarnings("unchecked")
    public static <U extends Message, T extends LHSerializable<U>> Class<U> getProtoBaseClass(Class<T> cls) {
        try {
            T t = cls.getDeclaredConstructor().newInstance();
            return (Class<U>) t.getProtoBaseClass();
        } catch (Exception exn) {
            throw new RuntimeException(exn);
        }
    }

    /*
     * The regex with which this is compliant is the same as the regex for
     * kubernetes hostnames.
     */
    public static String toLHName(String oldStr) {
        String str = new String(oldStr);
        str = str.toLowerCase();

        str = str.replaceAll("[. _\n]", "-");
        str = str.replaceAll("[^0-9a-z-]", "");
        str = str.replaceAll("-[-]+", "-");
        str = StringUtils.stripStart(str, "-");
        str = StringUtils.stripEnd(str, "-");
        if (str.length() >= 63) {
            str = str.substring(0, 54) + "-" + digestify(str);
        }
        if (!LHUtil.isValidLHName(str)) {
            throw new RuntimeException("Stupid programmer error.");
        }
        return str;
    }

    /**
     * TODO: THis needs more thought. We want the double to be searchable both
     * positive and
     * negative, and we want to be able to do range queries.
     */
    public static String toLhDbFormat(Double val) {
        return val == null ? "null" : String.format("%20.10f", val);
    }

    public static String toLhDbFormat(String val) {
        // TODO: Determine if we want to truncate this by just hashing it.
        return val;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> strToJsonArr(String jsonStr) {
        return LH_GSON.fromJson(jsonStr, List.class);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> strToJsonObj(String jsonStr) {
        return LH_GSON.fromJson(jsonStr, Map.class);
    }

    public static String b64Encode(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    public static String objToString(Object obj) {
        if (obj == null) return null;
        if (obj instanceof Map || obj instanceof List) {
            return LH_GSON.toJson(obj);
        }
        return obj.toString();
    }

    public static byte[] objToBytes(Object obj) {
        String s = objToString(obj);
        return s == null ? null : s.getBytes();
    }

    @SuppressWarnings("all")
    public static boolean deepEquals(Object left, Object right) {
        if (left == null && right == null) return true;
        if (left == null || right == null) return false;

        if (left.getClass() == Long.class) {
            left = Double.valueOf((Long) left);
        }
        if (right.getClass() == Long.class) {
            right = Double.valueOf((Long) right);
        }
        if (left.getClass() == Integer.class) {
            left = Double.valueOf((Integer) left);
        }
        if (right.getClass() == Integer.class) {
            right = Double.valueOf((Integer) right);
        }
        if (right.getClass() == Float.class) {
            right = Double.valueOf((Float) right);
        }
        if (left.getClass() == Float.class) {
            left = Double.valueOf((Float) left);
        }

        if (!left.getClass().equals(right.getClass())) {
            return false;
        }

        if (left instanceof List) {
            List<Object> lList = (List<Object>) left;
            List<Object> rList = (List<Object>) right;
            if (rList.size() != lList.size()) return false;

            for (int i = 0; i < lList.size(); i++) {
                if (!deepEquals(lList.get(i), rList.get(i))) {
                    return false;
                }
            }
            return true;
        } else if (left instanceof Map) {
            Map<String, Object> rMap = (Map<String, Object>) right;
            Map<String, Object> lMap = (Map<String, Object>) left;
            if (!lMap.keySet().equals(rMap.keySet())) return false;

            for (Map.Entry<String, Object> e : rMap.entrySet()) {
                if (!deepEquals(e.getValue(), lMap.get(e.getKey()))) {
                    return false;
                }
            }
            return true;
        } else {
            return left.equals(right);
        }
    }

    public static boolean isUserError(Throwable exn) {
        if (StatusRuntimeException.class.isAssignableFrom(exn.getClass())) {
            StatusRuntimeException sre = (StatusRuntimeException) exn;

            switch (sre.getStatus().getCode()) {
                case NOT_FOUND,
                        INVALID_ARGUMENT,
                        ALREADY_EXISTS,
                        OUT_OF_RANGE,
                        PERMISSION_DENIED,
                        UNAUTHENTICATED,
                        FAILED_PRECONDITION,
                        // RESOURCE_EXHAUSTED used for quota violations.
                        RESOURCE_EXHAUSTED:
                    return true;

                case OK,
                        UNKNOWN,
                        UNIMPLEMENTED,
                        UNAVAILABLE,
                        INTERNAL,
                        DEADLINE_EXCEEDED,
                        DATA_LOSS,
                        ABORTED,
                        CANCELLED:
            }
        }
        return false;
    }

    public static Optional<Date> nextDate(String cronExpression, Date dateAt) {
        CronParser quartzCronParser = new CronParser(CronDefinitionBuilder.instanceDefinitionFor(CronType.UNIX));
        Cron parsedQuartzCronExpression = quartzCronParser.parse(cronExpression);
        return ExecutionTime.forCron(parsedQuartzCronExpression)
                .nextExecution(ZonedDateTime.ofInstant(dateAt.toInstant(), ZoneId.systemDefault()))
                .map(zonedDateTime -> Date.from(zonedDateTime.toInstant()));
    }

    public static Date getCurrentWindowDate() {
        return Date.from(Instant.now().truncatedTo(ChronoUnit.MINUTES));
    }

    public static Date getPreviousWindowDate() {
        return Date.from(Instant.now().truncatedTo(ChronoUnit.MINUTES).minus(1, ChronoUnit.MINUTES));
    }

    /**
     * Converts a grouped-format storeKey to its legacy format.
     * Returns null if not a grouped-format key.
     * Should be deleted once legacy format is fully deprecated.
     */
    public static String toLegacyFormat(String fullStoreKey) {
        final String wfRunGroupedPrefix = "/" + Storeable.GROUPED_WF_RUN_PREFIX + "/";
        if (!fullStoreKey.contains(wfRunGroupedPrefix)) {
            return null;
        }
        final String[] parts = fullStoreKey.split("/");
        if (parts.length < 6) {
            return null;
        }
        final String prefix = parts[2];
        if (!prefix.equals(Storeable.GROUPED_WF_RUN_PREFIX)) {
            return null;
        }

        final String tenantId = parts[0];
        final String wfRunId = parts[3];
        final String storeableType = parts[4];
        final String getableType = parts[5];

        StringBuilder legacyKey = new StringBuilder()
                .append(tenantId)
                .append("/")
                .append(storeableType)
                .append("/")
                .append(getableType)
                .append("/")
                .append(wfRunId);

        if (parts.length > 6) {
            String restOfKey = String.join("/", Arrays.copyOfRange(parts, 6, parts.length));
            legacyKey.append("/").append(restOfKey);
        }
        return legacyKey.toString();
    }

    public enum LHComparisonRule {
        IDENTITY,
        MAGNITUDE,
        INCLUDES,
    }

    public static LHComparisonRule getRuleFromComparator(Comparator comparator) {
        switch (comparator) {
            case EQUALS:
            case NOT_EQUALS:
                return LHComparisonRule.IDENTITY;
            case GREATER_THAN:
            case GREATER_THAN_EQ:
            case LESS_THAN:
            case LESS_THAN_EQ:
                return LHComparisonRule.MAGNITUDE;
            case IN:
            case NOT_IN:
                return LHComparisonRule.INCLUDES;
            case UNRECOGNIZED:
        }
        return null;
    }
}
