package com.yunchi.rc.audit;

import org.springframework.stereotype.Component;

import java.lang.reflect.Array;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
public class SensitiveMasker {
    private static final Set<String> SECRET_FIELDS = Set.of(
            "sessionkey", "code", "wechatcode", "authorizationcode");

    public String maskPhone(String value) {
        return mask(value, 3, 4);
    }

    public String maskIdentity(String value) {
        return mask(value, 3, 4);
    }

    public String maskName(String value) {
        int length = value.codePointCount(0, value.length());
        if (length <= 1) {
            return "*";
        }
        int firstLength = Character.charCount(value.codePointAt(0));
        return value.substring(0, firstLength) + "*".repeat(length - 1);
    }

    public Map<String, Object> auditFields(Map<String, ?> fields) {
        if (fields == null || fields.isEmpty()) {
            return Map.of();
        }
        return maskMap(fields);
    }

    private Map<String, Object> maskMap(Map<?, ?> source) {
        Map<String, Object> masked = new LinkedHashMap<>();
        source.forEach((rawKey, value) -> {
            if (!(rawKey instanceof String key)) {
                return;
            }
            String normalized = normalize(key);
            if ("mustchangepassword".equals(normalized) && value instanceof Boolean) {
                masked.put(key, value);
                return;
            }
            if (isSecretField(normalized)) {
                return;
            }
            Object safe = maskValue(kindOf(normalized), value);
            if (safe != null) {
                masked.put(key, safe);
            }
        });
        return masked;
    }

    private Object maskValue(MaskKind kind, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            return maskMap(map);
        }
        if (value instanceof Iterable<?> values) {
            List<Object> masked = new ArrayList<>();
            for (Object item : values) {
                Object safe = maskValue(kind, item);
                if (safe != null) {
                    masked.add(safe);
                }
            }
            return masked;
        }
        if (value.getClass().isArray()) {
            List<Object> masked = new ArrayList<>();
            for (int index = 0; index < Array.getLength(value); index++) {
                Object safe = maskValue(kind, Array.get(value, index));
                if (safe != null) {
                    masked.add(safe);
                }
            }
            return masked;
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Enum<?> enumeration) {
            return enumeration.name();
        }
        if (value instanceof TemporalAccessor || value instanceof UUID) {
            return value.toString();
        }
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        if (!(value instanceof String text)) {
            return null;
        }
        return switch (kind) {
            case PHONE, ID -> mask(text, 3, 4);
            case NAME -> maskName(text);
            case NONE -> text;
        };
    }

    private static MaskKind kindOf(String key) {
        if (isPhoneField(key)) {
            return MaskKind.PHONE;
        }
        if (isIdField(key)) {
            return MaskKind.ID;
        }
        if (isNameField(key)) {
            return MaskKind.NAME;
        }
        return MaskKind.NONE;
    }

    private static boolean isPhoneField(String key) {
        return key.equals("phone") || key.equals("phones")
                || key.equals("mobile") || key.equals("mobiles")
                || key.endsWith("phone") || key.endsWith("phones")
                || key.endsWith("mobile") || key.endsWith("mobiles")
                || key.contains("phonelist") || key.contains("mobilelist")
                || key.contains("phonenumber") || key.contains("mobilenumber");
    }

    private static boolean isIdField(String key) {
        return key.contains("idcard") || key.contains("idno") || key.contains("idnumber")
                || key.contains("identitynumber") || key.contains("identityno")
                || key.equals("license") || key.equals("licenses") || key.contains("licenselist")
                || key.contains("licenseno") || key.contains("licensenumber")
                || key.contains("drivinglicense") || key.contains("driverlicense");
    }

    private static boolean isNameField(String key) {
        return key.equals("name") || key.equals("names")
                || key.equals("realname") || key.equals("realnames")
                || key.contains("realnamelist")
                || key.equals("contactname") || key.equals("contactnames") || key.contains("contactnamelist")
                || key.equals("personname") || key.equals("personnames") || key.contains("personnamelist")
                || key.equals("customername") || key.equals("customernames") || key.contains("customernamelist")
                || key.equals("passengername") || key.equals("passengernames") || key.contains("passengernamelist")
                || key.equals("drivername") || key.equals("drivernames") || key.contains("drivernamelist")
                || key.equals("employeename") || key.equals("employeenames") || key.contains("employeenamelist");
    }

    private String mask(String value, int prefix, int suffix) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        int length = value.codePointCount(0, value.length());
        if (length <= prefix + suffix) {
            return "*".repeat(length);
        }
        int prefixEnd = value.offsetByCodePoints(0, prefix);
        int suffixStart = value.offsetByCodePoints(0, length - suffix);
        return value.substring(0, prefixEnd)
                + "*".repeat(length - prefix - suffix)
                + value.substring(suffixStart);
    }

    private String normalize(String key) {
        return key.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
    }

    private boolean isSecretField(String key) {
        return SECRET_FIELDS.contains(key) || key.contains("password") || key.contains("token")
                || key.contains("sessionkey") || key.contains("secret") || key.contains("credential")
                || key.contains("wechatcode") || key.contains("authorizationcode");
    }

    private enum MaskKind {
        PHONE,
        ID,
        NAME,
        NONE
    }
}
