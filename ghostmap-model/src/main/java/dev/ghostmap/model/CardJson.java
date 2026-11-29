package dev.ghostmap.model;

import dev.ghostmap.model.TransactionCard.AspectKind;
import dev.ghostmap.model.TransactionCard.CardAspect;
import dev.ghostmap.model.TransactionCard.CardCodeVersion;
import dev.ghostmap.model.TransactionCard.CardEntry;
import dev.ghostmap.model.TransactionCard.CardGap;
import dev.ghostmap.model.TransactionCard.CardHop;
import dev.ghostmap.model.TransactionCard.CardLocation;
import dev.ghostmap.model.TransactionCard.CardRole;
import dev.ghostmap.model.TransactionCard.CardSummary;
import dev.ghostmap.model.TransactionCard.EntryKind;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** JDK-only JSON serialisation and draft 2020-12 schema validation for {@code ghostmap.card/v1}. */
public final class CardJson {
    public static final String SCHEMA_RESOURCE = "/schema/card-v1.json";

    private CardJson() {
    }

    /** Returns the canonical draft 2020-12 JSON Schema bundled with {@code ghostmap-model}. */
    public static String schemaResourceJson() {
        try (InputStream stream = CardJson.class.getResourceAsStream(SCHEMA_RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("missing bundled card schema resource: " + SCHEMA_RESOURCE);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("cannot read bundled card schema resource", exception);
        }
    }

    /** Serialises a card and validates the output JSON against {@code ghostmap.card/v1}. */
    public static String toJson(TransactionCard card) {
        if (card == null) {
            throw new NullPointerException("card");
        }
        StringBuilder json = new StringBuilder(2048);
        json.append('{');
        field(json, "schema", card.schema());
        comma(json);
        field(json, "cardId", card.cardId());
        comma(json);
        field(json, "snapshotId", card.snapshotId());
        comma(json);
        name(json, "codeVersion");
        writeCodeVersion(json, card.codeVersion());
        comma(json);
        name(json, "entry");
        writeEntry(json, card.entry());
        comma(json);
        name(json, "hops");
        writeHops(json, card.hops());
        comma(json);
        name(json, "gaps");
        writeGaps(json, card.gaps());
        comma(json);
        name(json, "summary");
        writeSummary(json, card.summary());
        json.append('}');
        String serialized = json.toString();
        List<String> violations = validate(serialized);
        if (!violations.isEmpty()) {
            throw new IllegalArgumentException("card failed schema validation: " + String.join("; ", violations));
        }
        return serialized;
    }

    /** Parses and validates a {@code ghostmap.card/v1} JSON payload. */
    public static TransactionCard fromJson(String json) {
        List<String> violations = validate(json);
        if (!violations.isEmpty()) {
            throw new IllegalArgumentException("invalid card JSON: " + String.join("; ", violations));
        }
        Map<String, Object> root = object(new JsonReader(json).read(), "card");
        String schema = string(required(root, "schema"), "schema");
        String cardId = string(required(root, "cardId"), "cardId");
        String snapshotId = string(required(root, "snapshotId"), "snapshotId");
        CardCodeVersion codeVersion = readCodeVersion(object(required(root, "codeVersion"), "codeVersion"));
        CardEntry entry = readEntry(object(required(root, "entry"), "entry"));
        List<CardHop> hops = readHops(array(required(root, "hops"), "hops"));
        List<CardGap> gaps = readGaps(array(required(root, "gaps"), "gaps"));
        CardSummary summary = readSummary(object(required(root, "summary"), "summary"));
        return new TransactionCard(schema, cardId, snapshotId, codeVersion, entry, hops, gaps, summary);
    }

    /**
     * Validates raw JSON against every rule in {@code schema/card-v1.json} (draft 2020-12).
     * Returns an empty list when valid, or human-readable violation messages when invalid.
     */
    public static List<String> validate(String json) {
        if (json == null) {
            return List.of("card JSON must not be null");
        }
        Object parsed;
        try {
            parsed = new JsonReader(json).read();
        } catch (IllegalArgumentException exception) {
            return List.of("malformed JSON: " + exception.getMessage());
        }
        List<String> errors = new ArrayList<>();
        if (!(parsed instanceof Map<?, ?> rawRoot)) {
            return List.of("root must be a JSON object");
        }
        Map<String, Object> root = stringKeyMap(rawRoot, "$", errors);
        requireFields(root, "$", List.of("schema", "cardId", "entry", "codeVersion", "snapshotId",
                "hops", "gaps", "summary"), errors);

        if (root.containsKey("schema")) {
            Object value = root.get("schema");
            if (!(value instanceof String s) || !TransactionCard.SCHEMA.equals(s)) {
                errors.add("$.schema must equal '" + TransactionCard.SCHEMA + "'");
            }
        }
        validateString(root.get("cardId"), "$.cardId", true, errors);
        validateString(root.get("snapshotId"), "$.snapshotId", true, errors);

        if (root.containsKey("codeVersion")) {
            validateCodeVersion(root.get("codeVersion"), errors);
        }
        if (root.containsKey("entry")) {
            validateEntry(root.get("entry"), errors);
        }
        if (root.containsKey("hops")) {
            validateHops(root.get("hops"), errors);
        }
        if (root.containsKey("gaps")) {
            validateGaps(root.get("gaps"), errors);
        }
        if (root.containsKey("summary")) {
            validateSummary(root.get("summary"), errors);
        }
        return List.copyOf(errors);
    }

    private static void validateCodeVersion(Object value, List<String> errors) {
        if (!(value instanceof Map<?, ?> raw)) {
            errors.add("$.codeVersion must be an object");
            return;
        }
        Map<String, Object> object = stringKeyMap(raw, "$.codeVersion", errors);
        requireFields(object, "$.codeVersion", List.of("commit", "dirty", "classHash"), errors);
        if (object.containsKey("repo")) {
            validateString(object.get("repo"), "$.codeVersion.repo", false, errors);
        }
        validateString(object.get("commit"), "$.codeVersion.commit", true, errors);
        if (object.containsKey("dirty") && !(object.get("dirty") instanceof Boolean)) {
            errors.add("$.codeVersion.dirty must be a boolean");
        }
        validateString(object.get("classHash"), "$.codeVersion.classHash", true, errors);
    }

    private static void validateEntry(Object value, List<String> errors) {
        if (!(value instanceof Map<?, ?> raw)) {
            errors.add("$.entry must be an object");
            return;
        }
        Map<String, Object> object = stringKeyMap(raw, "$.entry", errors);
        requireFields(object, "$.entry", List.of("nodeId", "kind", "trigger"), errors);
        validateString(object.get("nodeId"), "$.entry.nodeId", true, errors);
        validateEnum(object.get("kind"), EntryKind.class, "$.entry.kind", errors);
        validateString(object.get("trigger"), "$.entry.trigger", true, errors);
    }

    private static void validateHops(Object value, List<String> errors) {
        if (!(value instanceof List<?> list)) {
            errors.add("$.hops must be an array");
            return;
        }
        for (int index = 0; index < list.size(); index++) {
            String path = "$.hops[" + index + "]";
            Object item = list.get(index);
            if (!(item instanceof Map<?, ?> raw)) {
                errors.add(path + " must be an object");
                continue;
            }
            Map<String, Object> hop = stringKeyMap(raw, path, errors);
            requireFields(hop, path, List.of("seq", "depth", "nodeId", "role", "loc", "viaEdge",
                    "provenance", "confidence"), errors);
            validateNonNegativeInteger(hop.get("seq"), path + ".seq", errors);
            validateNonNegativeInteger(hop.get("depth"), path + ".depth", errors);
            validateString(hop.get("nodeId"), path + ".nodeId", true, errors);
            validateEnum(hop.get("role"), CardRole.class, path + ".role", errors);
            if (hop.containsKey("loc")) {
                validateLocation(hop.get("loc"), path + ".loc", true, errors);
            }
            if (hop.containsKey("viaEdge")) {
                Object via = hop.get("viaEdge");
                if (via != JsonNull.VALUE && !(via instanceof String)) {
                    errors.add(path + ".viaEdge must be a string or null");
                }
            }
            if (hop.containsKey("provenance")) {
                if (!(hop.get("provenance") instanceof List<?> provList)) {
                    errors.add(path + ".provenance must be an array");
                } else {
                    for (int pIndex = 0; pIndex < provList.size(); pIndex++) {
                        validateEnum(provList.get(pIndex), LayerId.class,
                                path + ".provenance[" + pIndex + "]", errors);
                    }
                }
            }
            validateNumberRange(hop.get("confidence"), path + ".confidence", 0.0, 1.0, errors);
            if (hop.containsKey("aspects")) {
                validateAspects(hop.get("aspects"), path + ".aspects", errors);
            }
        }
    }

    private static void validateAspects(Object value, String path, List<String> errors) {
        if (!(value instanceof List<?> list)) {
            errors.add(path + " must be an array");
            return;
        }
        for (int index = 0; index < list.size(); index++) {
            String itemPath = path + "[" + index + "]";
            Object item = list.get(index);
            if (!(item instanceof Map<?, ?> raw)) {
                errors.add(itemPath + " must be an object");
                continue;
            }
            Map<String, Object> aspect = stringKeyMap(raw, itemPath, errors);
            requireFields(aspect, itemPath, List.of("kind", "detail"), errors);
            validateEnum(aspect.get("kind"), AspectKind.class, itemPath + ".kind", errors);
            validateString(aspect.get("detail"), itemPath + ".detail", true, errors);
            if (aspect.containsKey("loc") && aspect.get("loc") != JsonNull.VALUE) {
                validateLocation(aspect.get("loc"), itemPath + ".loc", false, errors);
            }
        }
    }

    private static void validateGaps(Object value, List<String> errors) {
        if (!(value instanceof List<?> list)) {
            errors.add("$.gaps must be an array");
            return;
        }
        for (int index = 0; index < list.size(); index++) {
            String path = "$.gaps[" + index + "]";
            Object item = list.get(index);
            if (!(item instanceof Map<?, ?> raw)) {
                errors.add(path + " must be an object");
                continue;
            }
            Map<String, Object> gap = stringKeyMap(raw, path, errors);
            requireFields(gap, path, List.of("siteId", "dispatch", "fromNodeId", "loc"), errors);
            validateString(gap.get("siteId"), path + ".siteId", true, errors);
            validateString(gap.get("dispatch"), path + ".dispatch", true, errors);
            validateString(gap.get("fromNodeId"), path + ".fromNodeId", true, errors);
            if (gap.containsKey("loc")) {
                validateLocation(gap.get("loc"), path + ".loc", false, errors);
            }
            if (gap.containsKey("partialKey")) {
                Object key = gap.get("partialKey");
                if (key != JsonNull.VALUE && !(key instanceof String)) {
                    errors.add(path + ".partialKey must be a string or null");
                }
            }
            if (gap.containsKey("phantomsObserved")) {
                if (!(gap.get("phantomsObserved") instanceof List<?> phantoms)) {
                    errors.add(path + ".phantomsObserved must be an array");
                } else {
                    for (int pIndex = 0; pIndex < phantoms.size(); pIndex++) {
                        validateString(phantoms.get(pIndex),
                                path + ".phantomsObserved[" + pIndex + "]", false, errors);
                    }
                }
            }
        }
    }

    private static void validateSummary(Object value, List<String> errors) {
        if (!(value instanceof Map<?, ?> raw)) {
            errors.add("$.summary must be an object");
            return;
        }
        Map<String, Object> summary = stringKeyMap(raw, "$.summary", errors);
        requireFields(summary, "$.summary", List.of("hopCount", "minConfidence", "touches"), errors);
        validateNonNegativeInteger(summary.get("hopCount"), "$.summary.hopCount", errors);
        validateNumberRange(summary.get("minConfidence"), "$.summary.minConfidence", 0.0, 1.0, errors);
        if (summary.containsKey("touches")) {
            if (!(summary.get("touches") instanceof List<?> touches)) {
                errors.add("$.summary.touches must be an array");
            } else {
                for (int index = 0; index < touches.size(); index++) {
                    validateString(touches.get(index), "$.summary.touches[" + index + "]", false, errors);
                }
            }
        }
    }

    private static void validateLocation(Object value, String path, boolean strictRequired, List<String> errors) {
        if (!(value instanceof Map<?, ?> raw)) {
            errors.add(path + " must be an object");
            return;
        }
        Map<String, Object> loc = stringKeyMap(raw, path, errors);
        if (strictRequired) {
            requireFields(loc, path, List.of("file", "line"), errors);
        }
        if (loc.containsKey("file")) {
            validateString(loc.get("file"), path + ".file", true, errors);
        }
        if (loc.containsKey("line")) {
            validateInteger(loc.get("line"), path + ".line", errors);
        }
        if (loc.containsKey("url") && loc.get("url") != JsonNull.VALUE) {
            if (!(loc.get("url") instanceof String url)) {
                errors.add(path + ".url must be a URI string");
            } else {
                try {
                    URI uri = URI.create(url);
                    if (!uri.isAbsolute()) {
                        errors.add(path + ".url must be an absolute URI");
                    }
                } catch (IllegalArgumentException exception) {
                    errors.add(path + ".url is not a valid URI: " + url);
                }
            }
        }
    }

    private static void requireFields(Map<String, Object> object, String path, List<String> fields,
                                      List<String> errors) {
        for (String field : fields) {
            if (!object.containsKey(field)) {
                errors.add(path + " is missing required field '" + field + "'");
            }
        }
    }

    private static void validateString(Object value, String path, boolean requiredPresent, List<String> errors) {
        if (value == null) {
            return;
        }
        if (!(value instanceof String)) {
            errors.add(path + " must be a string");
        }
    }

    private static <E extends Enum<E>> void validateEnum(Object value, Class<E> enumType, String path,
                                                         List<String> errors) {
        if (value == null) {
            return;
        }
        if (!(value instanceof String name)) {
            errors.add(path + " must be a string enum");
            return;
        }
        try {
            Enum.valueOf(enumType, name);
        } catch (IllegalArgumentException exception) {
            errors.add(path + " has invalid enum value '" + name + "'");
        }
    }

    private static void validateInteger(Object value, String path, List<String> errors) {
        if (value == null) {
            return;
        }
        if (!(value instanceof BigDecimal number)) {
            errors.add(path + " must be an integer");
            return;
        }
        try {
            number.intValueExact();
        } catch (ArithmeticException exception) {
            errors.add(path + " must be an integer");
        }
    }

    private static void validateNonNegativeInteger(Object value, String path, List<String> errors) {
        if (value == null) {
            return;
        }
        if (!(value instanceof BigDecimal number)) {
            errors.add(path + " must be an integer >= 0");
            return;
        }
        try {
            if (number.intValueExact() < 0) {
                errors.add(path + " must be >= 0");
            }
        } catch (ArithmeticException exception) {
            errors.add(path + " must be an integer >= 0");
        }
    }

    private static void validateNumberRange(Object value, String path, double min, double max, List<String> errors) {
        if (value == null) {
            return;
        }
        if (!(value instanceof BigDecimal number)) {
            errors.add(path + " must be a number");
            return;
        }
        double d = number.doubleValue();
        if (!Double.isFinite(d) || d < min || d > max) {
            errors.add(path + " must be within [" + min + ", " + max + "]");
        }
    }

    private static Map<String, Object> stringKeyMap(Map<?, ?> raw, String path, List<String> errors) {
        Map<String, Object> result = new LinkedHashMap<>();
        raw.forEach((key, value) -> {
            if (key instanceof String stringKey) {
                result.put(stringKey, value);
            } else {
                errors.add(path + " contains a non-string key");
            }
        });
        return result;
    }

    private static void writeCodeVersion(StringBuilder json, CardCodeVersion version) {
        json.append('{');
        if (version.repo().isPresent()) {
            field(json, "repo", version.repo().orElseThrow());
            comma(json);
        }
        field(json, "commit", version.commit());
        comma(json);
        field(json, "dirty", version.dirty());
        comma(json);
        field(json, "classHash", version.classHash());
        json.append('}');
    }

    private static CardCodeVersion readCodeVersion(Map<String, Object> value) {
        Optional<String> repo = value.containsKey("repo")
                ? optionalString(value.get("repo"), "codeVersion.repo") : Optional.empty();
        return new CardCodeVersion(
                repo,
                string(required(value, "commit"), "codeVersion.commit"),
                bool(required(value, "dirty"), "codeVersion.dirty"),
                string(required(value, "classHash"), "codeVersion.classHash"));
    }

    private static void writeEntry(StringBuilder json, CardEntry entry) {
        json.append('{');
        field(json, "nodeId", entry.nodeId());
        comma(json);
        field(json, "kind", entry.kind().name());
        comma(json);
        field(json, "trigger", entry.trigger());
        json.append('}');
    }

    private static CardEntry readEntry(Map<String, Object> value) {
        return new CardEntry(
                string(required(value, "nodeId"), "entry.nodeId"),
                enumValue(EntryKind.class, required(value, "kind"), "entry.kind"),
                string(required(value, "trigger"), "entry.trigger"));
    }

    private static void writeHops(StringBuilder json, List<CardHop> hops) {
        json.append('[');
        for (int index = 0; index < hops.size(); index++) {
            if (index > 0) {
                comma(json);
            }
            CardHop hop = hops.get(index);
            json.append('{');
            field(json, "seq", hop.seq());
            comma(json);
            field(json, "depth", hop.depth());
            comma(json);
            field(json, "nodeId", hop.nodeId());
            comma(json);
            field(json, "role", hop.role().name());
            comma(json);
            name(json, "loc");
            writeLocation(json, hop.loc());
            comma(json);
            name(json, "viaEdge");
            writeOptionalString(json, hop.viaEdge());
            comma(json);
            name(json, "provenance");
            writeEnums(json, hop.provenance());
            comma(json);
            field(json, "confidence", hop.confidence());
            if (!hop.aspects().isEmpty()) {
                comma(json);
                name(json, "aspects");
                writeAspects(json, hop.aspects());
            }
            json.append('}');
        }
        json.append(']');
    }

    private static List<CardHop> readHops(List<Object> values) {
        List<CardHop> hops = new ArrayList<>(values.size());
        for (Object item : values) {
            Map<String, Object> hop = object(item, "hop");
            List<CardAspect> aspects = hop.containsKey("aspects")
                    ? readAspects(array(hop.get("aspects"), "hop.aspects")) : List.of();
            hops.add(new CardHop(
                    integer(required(hop, "seq"), "hop.seq"),
                    integer(required(hop, "depth"), "hop.depth"),
                    string(required(hop, "nodeId"), "hop.nodeId"),
                    enumValue(CardRole.class, required(hop, "role"), "hop.role"),
                    readLocation(object(required(hop, "loc"), "hop.loc")),
                    optionalString(required(hop, "viaEdge"), "hop.viaEdge"),
                    readEnumSet(array(required(hop, "provenance"), "hop.provenance"), LayerId.class, "hop.provenance"),
                    decimal(required(hop, "confidence"), "hop.confidence").doubleValue(),
                    aspects));
        }
        return List.copyOf(hops);
    }

    private static void writeAspects(StringBuilder json, List<CardAspect> aspects) {
        json.append('[');
        for (int index = 0; index < aspects.size(); index++) {
            if (index > 0) {
                comma(json);
            }
            CardAspect aspect = aspects.get(index);
            json.append('{');
            field(json, "kind", aspect.kind().name());
            comma(json);
            field(json, "detail", aspect.detail());
            if (aspect.loc().isPresent()) {
                comma(json);
                name(json, "loc");
                writeLocation(json, aspect.loc().orElseThrow());
            }
            json.append('}');
        }
        json.append(']');
    }

    private static List<CardAspect> readAspects(List<Object> values) {
        List<CardAspect> aspects = new ArrayList<>(values.size());
        for (Object item : values) {
            Map<String, Object> aspect = object(item, "aspect");
            Optional<CardLocation> loc = aspect.containsKey("loc") && aspect.get("loc") != JsonNull.VALUE
                    ? Optional.of(readLocation(object(aspect.get("loc"), "aspect.loc")))
                    : Optional.empty();
            aspects.add(new CardAspect(
                    enumValue(AspectKind.class, required(aspect, "kind"), "aspect.kind"),
                    string(required(aspect, "detail"), "aspect.detail"),
                    loc));
        }
        return List.copyOf(aspects);
    }

    private static void writeGaps(StringBuilder json, List<CardGap> gaps) {
        json.append('[');
        for (int index = 0; index < gaps.size(); index++) {
            if (index > 0) {
                comma(json);
            }
            CardGap gap = gaps.get(index);
            json.append('{');
            field(json, "siteId", gap.siteId());
            comma(json);
            field(json, "dispatch", gap.dispatch());
            comma(json);
            field(json, "fromNodeId", gap.fromNodeId());
            comma(json);
            name(json, "loc");
            writeLocation(json, gap.loc());
            comma(json);
            name(json, "partialKey");
            writeOptionalString(json, gap.partialKey());
            comma(json);
            name(json, "phantomsObserved");
            writeStrings(json, gap.phantomsObserved());
            json.append('}');
        }
        json.append(']');
    }

    private static List<CardGap> readGaps(List<Object> values) {
        List<CardGap> gaps = new ArrayList<>(values.size());
        for (Object item : values) {
            Map<String, Object> gap = object(item, "gap");
            Optional<String> partialKey = gap.containsKey("partialKey")
                    ? optionalString(gap.get("partialKey"), "gap.partialKey") : Optional.empty();
            List<String> phantoms = gap.containsKey("phantomsObserved")
                    ? readStrings(array(gap.get("phantomsObserved"), "gap.phantomsObserved"), "gap.phantomsObserved")
                    : List.of();
            gaps.add(new CardGap(
                    string(required(gap, "siteId"), "gap.siteId"),
                    string(required(gap, "dispatch"), "gap.dispatch"),
                    string(required(gap, "fromNodeId"), "gap.fromNodeId"),
                    readLocation(object(required(gap, "loc"), "gap.loc")),
                    partialKey,
                    phantoms));
        }
        return List.copyOf(gaps);
    }

    private static void writeSummary(StringBuilder json, CardSummary summary) {
        json.append('{');
        field(json, "hopCount", summary.hopCount());
        comma(json);
        field(json, "minConfidence", summary.minConfidence());
        comma(json);
        name(json, "touches");
        writeStrings(json, summary.touches());
        json.append('}');
    }

    private static CardSummary readSummary(Map<String, Object> value) {
        return new CardSummary(
                integer(required(value, "hopCount"), "summary.hopCount"),
                decimal(required(value, "minConfidence"), "summary.minConfidence").doubleValue(),
                readStrings(array(required(value, "touches"), "summary.touches"), "summary.touches"));
    }

    private static void writeLocation(StringBuilder json, CardLocation loc) {
        json.append('{');
        field(json, "file", loc.file());
        comma(json);
        field(json, "line", loc.line());
        if (loc.url().isPresent()) {
            comma(json);
            field(json, "url", loc.url().orElseThrow());
        }
        json.append('}');
    }

    private static CardLocation readLocation(Map<String, Object> value) {
        Optional<String> url = value.containsKey("url") && value.get("url") != JsonNull.VALUE
                ? Optional.of(string(value.get("url"), "loc.url")) : Optional.empty();
        return new CardLocation(
                string(required(value, "file"), "loc.file"),
                integer(required(value, "line"), "loc.line"),
                url);
    }

    private static void writeStrings(StringBuilder json, List<String> values) {
        json.append('[');
        for (int index = 0; index < values.size(); index++) {
            if (index > 0) {
                comma(json);
            }
            quote(json, values.get(index));
        }
        json.append(']');
    }

    private static List<String> readStrings(List<Object> values, String path) {
        List<String> result = new ArrayList<>(values.size());
        for (Object value : values) {
            result.add(string(value, path));
        }
        return List.copyOf(result);
    }

    private static void writeEnums(StringBuilder json, Set<? extends Enum<?>> values) {
        List<String> names = values.stream().sorted(Comparator.comparingInt(Enum::ordinal))
                .map(Enum::name).toList();
        writeStrings(json, names);
    }

    private static <E extends Enum<E>> Set<E> readEnumSet(List<Object> values, Class<E> type, String path) {
        Set<E> result = EnumSet.noneOf(type);
        for (Object value : values) {
            result.add(enumValue(type, value, path));
        }
        return Set.copyOf(result);
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, Object value, String path) {
        String name = string(value, path);
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(path + " has unknown value " + name, exception);
        }
    }

    private static Optional<String> optionalString(Object value, String path) {
        return value == JsonNull.VALUE ? Optional.empty() : Optional.of(string(value, path));
    }

    private static void writeOptionalString(StringBuilder json, Optional<String> value) {
        if (value.isPresent()) {
            quote(json, value.orElseThrow());
        } else {
            json.append("null");
        }
    }

    private static Object required(Map<String, Object> object, String key) {
        if (!object.containsKey(key)) {
            throw new IllegalArgumentException("missing required JSON field: " + key);
        }
        return object.get(key);
    }

    private static Map<String, Object> object(Object value, String path) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(path + " must be an object");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, item) -> {
            if (!(key instanceof String stringKey)) {
                throw new IllegalArgumentException(path + " has a non-string key");
            }
            result.put(stringKey, item);
        });
        return result;
    }

    private static List<Object> array(Object value, String path) {
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException(path + " must be an array");
        }
        return new ArrayList<>(list);
    }

    private static String string(Object value, String path) {
        if (!(value instanceof String string)) {
            throw new IllegalArgumentException(path + " must be a string");
        }
        return string;
    }

    private static boolean bool(Object value, String path) {
        if (!(value instanceof Boolean bool)) {
            throw new IllegalArgumentException(path + " must be a boolean");
        }
        return bool;
    }

    private static BigDecimal decimal(Object value, String path) {
        if (!(value instanceof BigDecimal decimal)) {
            throw new IllegalArgumentException(path + " must be a number");
        }
        return decimal;
    }

    private static int integer(Object value, String path) {
        try {
            return decimal(value, path).intValueExact();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(path + " must be an integer", exception);
        }
    }

    private static void name(StringBuilder json, String name) {
        quote(json, name);
        json.append(':');
    }

    private static void field(StringBuilder json, String name, String value) {
        name(json, name);
        quote(json, value);
    }

    private static void field(StringBuilder json, String name, boolean value) {
        name(json, name);
        json.append(value);
    }

    private static void field(StringBuilder json, String name, int value) {
        name(json, name);
        json.append(value);
    }

    private static void field(StringBuilder json, String name, double value) {
        name(json, name);
        json.append(Double.toString(value));
    }

    private static void comma(StringBuilder json) {
        json.append(',');
    }

    private static void quote(StringBuilder json, String value) {
        json.append('"');
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\b' -> json.append("\\b");
                case '\f' -> json.append("\\f");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                default -> {
                    if (character < 0x20) {
                        json.append(String.format("\\u%04x", (int) character));
                    } else {
                        json.append(character);
                    }
                }
            }
        }
        json.append('"');
    }

    private enum JsonNull {
        VALUE
    }

    private static final class JsonReader {
        private final String input;
        private int position;

        private JsonReader(String input) {
            if (input == null) {
                throw new NullPointerException("json");
            }
            this.input = input;
        }

        private Object read() {
            skipWhitespace();
            Object value = readValue();
            skipWhitespace();
            if (position != input.length()) {
                throw error("unexpected trailing content");
            }
            return value;
        }

        private Object readValue() {
            skipWhitespace();
            if (position >= input.length()) {
                throw error("expected a value");
            }
            return switch (input.charAt(position)) {
                case '{' -> readObject();
                case '[' -> readArray();
                case '"' -> readString();
                case 't' -> readLiteral("true", Boolean.TRUE);
                case 'f' -> readLiteral("false", Boolean.FALSE);
                case 'n' -> readLiteral("null", JsonNull.VALUE);
                default -> readNumber();
            };
        }

        private Map<String, Object> readObject() {
            expect('{');
            Map<String, Object> object = new LinkedHashMap<>();
            skipWhitespace();
            if (consume('}')) {
                return object;
            }
            while (true) {
                skipWhitespace();
                if (position >= input.length() || input.charAt(position) != '"') {
                    throw error("expected an object key");
                }
                String key = readString();
                skipWhitespace();
                expect(':');
                Object previous = object.putIfAbsent(key, readValue());
                if (previous != null) {
                    throw error("duplicate object key: " + key);
                }
                skipWhitespace();
                if (consume('}')) {
                    return object;
                }
                expect(',');
            }
        }

        private List<Object> readArray() {
            expect('[');
            List<Object> array = new ArrayList<>();
            skipWhitespace();
            if (consume(']')) {
                return array;
            }
            while (true) {
                array.add(readValue());
                skipWhitespace();
                if (consume(']')) {
                    return array;
                }
                expect(',');
            }
        }

        private String readString() {
            expect('"');
            StringBuilder builder = new StringBuilder();
            while (position < input.length()) {
                char character = input.charAt(position++);
                if (character == '"') {
                    return builder.toString();
                }
                if (character == '\\') {
                    if (position >= input.length()) {
                        throw error("unterminated escape sequence");
                    }
                    char escape = input.charAt(position++);
                    switch (escape) {
                        case '"', '\\', '/' -> builder.append(escape);
                        case 'b' -> builder.append('\b');
                        case 'f' -> builder.append('\f');
                        case 'n' -> builder.append('\n');
                        case 'r' -> builder.append('\r');
                        case 't' -> builder.append('\t');
                        case 'u' -> builder.append(readUnicode());
                        default -> throw error("invalid escape: \\" + escape);
                    }
                } else if (character < 0x20) {
                    throw error("unescaped control character in string");
                } else {
                    builder.append(character);
                }
            }
            throw error("unterminated string");
        }

        private char readUnicode() {
            if (position + 4 > input.length()) {
                throw error("incomplete unicode escape");
            }
            String hex = input.substring(position, position + 4);
            position += 4;
            try {
                return (char) Integer.parseInt(hex, 16);
            } catch (NumberFormatException exception) {
                throw error("invalid unicode escape: \\u" + hex);
            }
        }

        private Object readLiteral(String literal, Object value) {
            if (!input.startsWith(literal, position)) {
                throw error("unexpected token");
            }
            position += literal.length();
            return value;
        }

        private BigDecimal readNumber() {
            int start = position;
            if (position < input.length() && input.charAt(position) == '-') {
                position++;
            }
            if (position >= input.length()) {
                throw error("expected number");
            }
            if (input.charAt(position) == '0') {
                position++;
            } else if (Character.isDigit(input.charAt(position))) {
                while (position < input.length() && Character.isDigit(input.charAt(position))) {
                    position++;
                }
            } else {
                throw error("expected number");
            }
            if (position < input.length() && input.charAt(position) == '.') {
                position++;
                int fracStart = position;
                while (position < input.length() && Character.isDigit(input.charAt(position))) {
                    position++;
                }
                if (position == fracStart) {
                    throw error("expected fractional digits");
                }
            }
            if (position < input.length() && (input.charAt(position) == 'e' || input.charAt(position) == 'E')) {
                position++;
                if (position < input.length() && (input.charAt(position) == '+' || input.charAt(position) == '-')) {
                    position++;
                }
                int expStart = position;
                while (position < input.length() && Character.isDigit(input.charAt(position))) {
                    position++;
                }
                if (position == expStart) {
                    throw error("expected exponent digits");
                }
            }
            return new BigDecimal(input.substring(start, position));
        }

        private void skipWhitespace() {
            while (position < input.length()) {
                char character = input.charAt(position);
                if (character == ' ' || character == '\n' || character == '\r' || character == '\t') {
                    position++;
                } else {
                    return;
                }
            }
        }

        private void expect(char expected) {
            if (position >= input.length() || input.charAt(position) != expected) {
                throw error("expected '" + expected + "'");
            }
            position++;
        }

        private boolean consume(char expected) {
            if (position < input.length() && input.charAt(position) == expected) {
                position++;
                return true;
            }
            return false;
        }

        private IllegalArgumentException error(String message) {
            return new IllegalArgumentException(message + " at position " + position);
        }
    }
}
