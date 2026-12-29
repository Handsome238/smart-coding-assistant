package cn.edu.smartcoding.backend.tutor;

import cn.edu.smartcoding.backend.common.ApiException;
import cn.edu.smartcoding.backend.config.AppProperties;
import cn.edu.smartcoding.backend.exercise.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ExtractionValidationTest {
    final ObjectMapper mapper=new ObjectMapper();
    final AppProperties props=new AppProperties(null,new AppProperties.Limits(65536,16384,2,0,0,0,0,0,0,30,20000,0,0,0,0),null);
    final ExtractionController controller=new ExtractionController(null,new ExerciseDefinitionValidator(),
            new ExerciseTestCaseValidator(props,mapper),null,null,null,mapper,props);
    final ExerciseDtos.Draft draft=new ExerciseDtos.Draft("ex",1,"统计","返回数组长度",null,null,null);

    ObjectNode candidate() throws Exception {
        return mapper.readValue("""
             {"proposedDefinition":{"title":"统计","statement":"返回数组长度","constraints":[],
                "entrySpec":{"mode":"JAVA_METHOD","className":"Solution","methodName":null,
                 "parameters":[{"name":"nums","type":"int[]"}],"returnType":"int"},
                "inputSchema":{"type":"object","additionalProperties":false,"required":["nums"],
                 "properties":{"nums":{"type":"array","items":{"type":"integer"}}}},
                "outputSchema":{"type":"integer"},"constraintsConfirmed":true},
              "fieldSources":[{"field":"title","origin":"USER_TEXT","quote":"统计"}],
              "ambiguities":[],"testSuggestions":[]}
             """,ObjectNode.class);
    }
    @Test void titleAndMissingNameAreHandledAsDraftOnly() throws Exception {
        var output=candidate();
        controller.validate(output,draft,"JAVA_METHOD");
        assertThat(output.at("/proposedDefinition/entrySpec/methodName").asText()).isEqualTo("solve");
        assertThat(output.at("/ambiguities/0/question").asText()).contains("确认");
        assertThat(output.at("/fieldSources/1/origin").asText()).isEqualTo("MODEL_INFERRED");
        assertThat(output.at("/proposedDefinition/constraintsConfirmed").booleanValue()).isFalse();
    }
    @Test void noInventedQuoteOrEntrySwitch() throws Exception {
        var output=candidate();
        assertThatThrownBy(()->controller.validate(output,draft,"JAVA_MAIN")).isInstanceOf(ApiException.class);
        ((ObjectNode)output.at("/fieldSources/0")).put("field","statement");
        assertThatThrownBy(()->controller.validate(output,draft,"JAVA_METHOD")).isInstanceOf(ApiException.class);
        ((ObjectNode)output.at("/fieldSources/0")).put("quote","未出现");
        assertThatThrownBy(()->controller.validate(output,draft,"JAVA_METHOD")).isInstanceOf(ApiException.class);
    }
}
