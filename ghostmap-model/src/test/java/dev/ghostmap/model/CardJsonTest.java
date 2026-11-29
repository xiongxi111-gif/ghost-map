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
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CardJsonTest {
    private static final String HASH_A = "sha256:" + "a".repeat(64);
    private static final String HASH_B = "sha256:" + "b".repeat(64);
    private static final String HASH_C = "sha256:" + "c".repeat(64);

    @Test
    void bundledSchemaResourceMatchesDraft202012AndRoundTripsValidCard() {
        String schema = CardJson.schemaResourceJson();
        assertTrue(schema.contains("https://json-schema.org/draft/2020-12/schema"));
        assertTrue(schema.contains("ghostmap.card/v1"));

        TransactionCard card = new TransactionCard(
                TransactionCard.SCHEMA,
                HASH_A,
                HASH_B,
                new CardCodeVersion(Optional.of("https://github.com/example/petclinic"), "deadbeef", false, HASH_C),
                new CardEntry("e:http:GET /owners/{ownerId}", EntryKind.HTTP, "GET /owners/{ownerId}"),
                List.of(
                        new CardHop(0, 0, "e:http:GET /owners/{ownerId}", CardRole.ENTRY,
                                new CardLocation("src/main/java/OwnerController.java", 15,
                                        Optional.of("https://github.com/example/petclinic/blob/deadbeef/src/main/java/OwnerController.java#L15")),
                                Optional.empty(), Set.of(LayerId.BYTECODE), 1.0, List.of()),
                        new CardHop(1, 1, "m:sample.OwnerController#showOwner(I)V", CardRole.CONTROLLER,
                                new CardLocation("src/main/java/OwnerController.java", 16),
                                Optional.of(HASH_C), Set.of(LayerId.AST, LayerId.BYTECODE), 0.95,
                                List.of(new CardAspect(AspectKind.TRANSACTION, "@Transactional",
                                        Optional.of(new CardLocation("src/main/java/OwnerController.java", 15)))))),
                List.of(new CardGap("s:m:sample.OwnerController#showOwner(I)V@12", "DYNAMIC",
                        "m:sample.OwnerController#showOwner(I)V",
                        new CardLocation("src/main/java/OwnerController.java", 18),
                        Optional.of("handler."), List.of("m:sample.DynamicHandler#run()V"))),
                new CardSummary(2, 0.95, List.of("x:jdbc:owners")));

        String json = CardJson.toJson(card);
        assertTrue(CardJson.validate(json).isEmpty(), () -> "unexpected violations: " + CardJson.validate(json));
        assertEquals(card, CardJson.fromJson(json));
    }

    @Test
    void schemaValidatorRejectsInvalidSchemaMissingFieldsAndBadValues() {
        List<String> wrongSchema = CardJson.validate("""
                {"schema":"ghostmap.card/v99","cardId":"c1","snapshotId":"s1",
                 "codeVersion":{"commit":"abc","dirty":false,"classHash":"h"},
                 "entry":{"nodeId":"e:main:A#main","kind":"MAIN","trigger":"A#main"},
                 "hops":[],"gaps":[],"summary":{"hopCount":0,"minConfidence":1.0,"touches":[]}}
                """);
        assertFalse(wrongSchema.isEmpty());
        assertTrue(wrongSchema.stream().anyMatch(v -> v.contains("$.schema")));

        List<String> missingRequired = CardJson.validate("""
                {"schema":"ghostmap.card/v1","cardId":"c1"}
                """);
        assertTrue(missingRequired.stream().anyMatch(v -> v.contains("snapshotId")));
        assertTrue(missingRequired.stream().anyMatch(v -> v.contains("codeVersion")));
        assertTrue(missingRequired.stream().anyMatch(v -> v.contains("hops")));

        List<String> invalidHop = CardJson.validate("""
                {"schema":"ghostmap.card/v1","cardId":"c1","snapshotId":"s1",
                 "codeVersion":{"commit":"abc","dirty":false,"classHash":"h"},
                 "entry":{"nodeId":"e:http:GET /x","kind":"BOGUS","trigger":"GET /x"},
                 "hops":[{"seq":-1,"depth":0,"nodeId":"n1","role":"UNKNOWN_ROLE",
                          "loc":{"file":"A.java","line":1,"url":"not-a-uri"},
                          "viaEdge":null,"provenance":["AST"],"confidence":1.5}],
                 "gaps":[{"siteId":"s1","dispatch":"DYNAMIC","fromNodeId":"m1","loc":{"file":"A.java","line":2}}],
                 "summary":{"hopCount":1,"minConfidence":0.5,"touches":[]}}
                """);
        assertTrue(invalidHop.stream().anyMatch(v -> v.contains("$.entry.kind")));
        assertTrue(invalidHop.stream().anyMatch(v -> v.contains("$.hops[0].seq")));
        assertTrue(invalidHop.stream().anyMatch(v -> v.contains("$.hops[0].role")));
        assertTrue(invalidHop.stream().anyMatch(v -> v.contains("$.hops[0].loc.url")));
        assertTrue(invalidHop.stream().anyMatch(v -> v.contains("$.hops[0].confidence")));

        assertThrows(IllegalArgumentException.class, () -> CardJson.fromJson("{\"schema\":\"ghostmap.card/v1\"}"));
    }
}
