package cn.edu.smartcoding.backend.problem;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.exercise.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Only the offline import process writes this table. A published version is immutable. */
@Repository
public class ProblemCatalog {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    private final ExerciseDefinitionValidator definitions;
    public ProblemCatalog(JdbcTemplate db, ObjectMapper mapper, ExerciseDefinitionValidator definitions) {
        this.db = db;
        this.mapper = mapper;
        this.definitions = definitions;
    }
    public record Problem(String id, long version, long testVersion, ExerciseDefinition definition,
                          ObjectNode metadata, ArrayNode cases, ObjectNode reference) {
        public void domain(JsonNode value) {
            if (metadata.has("equalLength")) {
                var groups = metadata.get("equalLength");
                if (!groups.isArray() || groups.isEmpty()) throw new IllegalStateException("Invalid equalLength");
                for (var group : groups) {
                    if (!group.isArray() || group.size()<2) throw new IllegalStateException("Invalid equalLength group");
                    var seen = new HashSet<String>();
                    int length = -1;
                    for (var field : group) {
                        if (!field.isTextual() || !seen.add(field.textValue()) ||
                                !"array".equals(definition.inputSchema().path("properties").path(field.textValue()).path("type").asText()))
                            throw new IllegalStateException("Invalid equalLength field");
                        var input = value.path(field.textValue());
                        if (!input.isArray() || (length>=0 && input.size()!=length))
                            throw new ApiException(400,"INPUT_INVALID","同组数组的长度必须相同");
                        length = input.size();
                    }
                }
            }
            sorted(value,"nonDecreasing",false);
            sorted(value,"strictlyIncreasing",true);
        }
        private void sorted(JsonNode value,String rule,boolean strict) {
            for (var key : metadata.path(rule)) {
                var array = value.path(key.asText());
                if (!array.isArray()) throw bad("input");
                for (int i=1; i<array.size(); i++) {
                    if (!array.get(i).isInt() || !array.get(i-1).isInt() || Integer.compare(array.get(i).intValue(),array.get(i-1).intValue()) < (strict ? 1 : 0))
                        throw new ApiException(400,"INPUT_INVALID",strict ? "数组必须严格递增" : "数组必须非递减");
                }
            }
        }
    }
    public Problem read(String key, Long version) {
        var sql = "SELECT * FROM published_problem WHERE problem_id=?" +
                (version == null ? " ORDER BY problem_version DESC LIMIT 1" : " AND problem_version=?");
        return db.query(sql,(rs,i) -> {
            try {
                var definition = mapper.readValue(rs.getString("definition_json"),ExerciseDefinition.class);
                definitions.validate(definition);
                return new Problem(key,rs.getLong("problem_version"),rs.getLong("test_version"),definition,
                        mapper.readValue(rs.getString("metadata_json"),ObjectNode.class),
                        mapper.readValue(rs.getString("suite_json"),ArrayNode.class),
                        mapper.readValue(rs.getString("reference_json"),ObjectNode.class));
            } catch (java.io.IOException e) { throw new IllegalStateException("Invalid published content",e); }
        }, version == null ? new Object[]{id(key)} : new Object[]{id(key),version}).stream()
                .findFirst().orElseThrow(Fields::missing);
    }
    public List<String> published() {
        return db.queryForList("SELECT DISTINCT problem_id FROM published_problem ORDER BY problem_id",String.class);
    }
}
