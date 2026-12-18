package io.dataease.api.ai.knowledge;

import jakarta.validation.constraints.*;
import java.util.List;

/** Report knowledge and declarative recipes; no credentials, executable SQL or resource grants. */
public final class AiKnowledgeDtos {
    private AiKnowledgeDtos() {}
    public enum Kind { BUSINESS_RULE, PREFERENCE, RECIPE, METRIC }
    public record Metric(@NotBlank @Size(max=80) String grain, @NotBlank @Size(max=24) String unit) {}
    public record Entry(String id, Kind kind, String title, String content, String datasetId,
                        List<String> keywords, List<String> stages, boolean enabled,
                        long version, long createdAt, long updatedAt, Metric metric) {
        public Entry(String id, Kind kind, String title, String content, String datasetId,
                     List<String> keywords, List<String> stages, boolean enabled,
                     long version, long createdAt, long updatedAt) {
            this(id, kind, title, content, datasetId, keywords, stages, enabled, version, createdAt, updatedAt, null);
        }
    }
    public record Profile(long revision, List<Entry> entries, List<Entry> versions, boolean subscribed) {
        public Profile(long revision, List<Entry> entries, List<Entry> versions) {
            this(revision, entries, versions, false);
        }
    }
    public record DictionaryView(long revision, boolean canManage, List<Entry> entries) {}
    public record Subscription(@NotNull @Min(0) Long expectedRevision, @NotNull Boolean subscribed) {}
    public record Privacy(long revision) {}
    public record Mutation(@NotNull @Min(0) Long expectedRevision,
                           @Size(max=36) String id,
                           @NotNull Kind kind,
                           @NotBlank @Size(max=80) String title,
                           @NotBlank @Size(max=1000) String content,
                           @Size(max=19) String datasetId,
                           @Size(max=8) List<@NotBlank @Size(max=32) String> keywords,
                           @Size(max=8) List<@NotBlank @Size(max=32) String> stages,
                           @NotNull Boolean enabled, @jakarta.validation.Valid Metric metric) {
        public Mutation(Long expectedRevision, String id, Kind kind, String title, String content,
                        String datasetId, List<String> keywords, List<String> stages, Boolean enabled) {
            this(expectedRevision, id, kind, title, content, datasetId, keywords, stages, enabled, null);
        }
    }
    public record Remove(@NotNull @Min(0) Long expectedRevision, @NotBlank @Size(max=36) String id) {}
    public record Clear(@NotNull @Min(0) Long expectedRevision) {}
    public record Restore(@NotNull @Min(0) Long expectedRevision,@NotBlank @Size(max=36) String id,
                          @NotNull @Min(1) Long version) {}
    public record Remember(@NotNull @Min(0) Long expectedRevision,
                           @NotBlank @Size(max=100) String sessionId,
                           @NotBlank @Size(max=100) String executionId,
                           @NotBlank @Size(max=100) String contextVersion,
                           @NotBlank @Size(max=100) String draftVersion,
                           @NotBlank @Size(max=80) String title) {}
}
