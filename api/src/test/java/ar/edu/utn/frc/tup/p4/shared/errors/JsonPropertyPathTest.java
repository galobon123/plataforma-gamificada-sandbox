package ar.edu.utn.frc.tup.p4.shared.errors;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Bean Validation reports Java paths; clients only know the JSON names they sent. */
class JsonPropertyPathTest {

    static class Source {
        @JsonProperty("repo_url")
        String repoUrl;
        String branch;
    }

    static class Base {
        @JsonProperty("inherited_field")
        String inheritedField;
    }

    static class Body extends Base {
        @JsonProperty("profile_id")
        String profileId;
        Source source;
        @JsonProperty("")
        String blankAnnotation;
        List<Source> sources;
    }

    @Test
    void renamesAPropertyWithAJsonPropertyAnnotation() {
        assertEquals("profile_id", JsonPropertyPath.of(Body.class, "profileId"));
    }

    @Test
    void keepsTheJavaNameWhenThereIsNoAnnotation() {
        assertEquals("source", JsonPropertyPath.of(Body.class, "source"));
    }

    @Test
    void keepsTheJavaNameWhenTheAnnotationValueIsEmpty() {
        assertEquals("blankAnnotation", JsonPropertyPath.of(Body.class, "blankAnnotation"));
    }

    @Test
    void resolvesNestedSegmentsAgainstTheTypeOfEachField() {
        assertEquals("source.repo_url", JsonPropertyPath.of(Body.class, "source.repoUrl"));
        assertEquals("source.branch", JsonPropertyPath.of(Body.class, "source.branch"));
    }

    @Test
    void findsFieldsDeclaredInASuperclass() {
        assertEquals("inherited_field", JsonPropertyPath.of(Body.class, "inheritedField"));
    }

    @Test
    void preservesTheIndexSuffixOfACollectionSegment() {
        assertEquals("sources[2]", JsonPropertyPath.of(Body.class, "sources[2]"));
    }

    @Test
    void anUnresolvableSegmentAndEverythingAfterItKeepTheirJavaName() {
        assertEquals("source.unknown.repoUrl", JsonPropertyPath.of(Body.class, "source.unknown.repoUrl"));
        assertEquals("nothing.profileId", JsonPropertyPath.of(Body.class, "nothing.profileId"));
    }

    @Test
    void aCollectionElementTypeIsNotResolvedBecauseOnlyTheRawFieldTypeIsKnown() {
        // List<Source> erases to List, so the element property cannot be renamed; the Java name is kept.
        assertEquals("sources[0].repoUrl", JsonPropertyPath.of(Body.class, "sources[0].repoUrl"));
    }
}
