package cn.edu.smartcoding.backend.tutor;

import cn.edu.smartcoding.backend.common.*;
import cn.edu.smartcoding.backend.runner.*;
import cn.edu.smartcoding.backend.submission.Contexts;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.mockito.ArgumentCaptor;

class ModelPolicyTest {
    private final ObjectMapper json=new ObjectMapper();

    @Test void requireBothFilesForSelectedVersion(@TempDir Path root) throws Exception {
        assertThatThrownBy(() -> new SpringModelGateway(false,"","","","../v0",false))
                .isInstanceOf(IllegalArgumentException.class);
        var previous=Thread.currentThread().getContextClassLoader();
        try (var isolated=new URLClassLoader(new java.net.URL[]{root.toUri().toURL()},null)) {
            Thread.currentThread().setContextClassLoader(isolated);
            for (String op : new String[]{"extraction","tutor"}) {
                var file=root.resolve("prompts/"+op+"/v2.md");
                Files.createDirectories(file.getParent());
                Files.writeString(file,"fixture-"+op);
            }
            var gateway=new SpringModelGateway(false,"","","","v2",false);
            assertThat(gateway.promptVersion()).isEqualTo("v2");
            assertThat(gateway.evidenceEnabled()).isFalse();
            assertThatThrownBy(() -> new SpringModelGateway(false,"","","","v3",false))
                    .isInstanceOf(java.io.IOException.class);
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    @Test void comparisonWithoutEvidenceCannotReadHistoryOrTriggerTests() throws Exception {
        var store=mock(WorkspaceStore.class);
        var contexts=mock(Contexts.class);
        var model=mock(ModelCalls.class);
        var runner=mock(RunnerClient.class);
        var jobs=mock(JobFactory.class);
        var service=new TutorService(store,json,contexts,model,null,runner,jobs,null,null);
        var sub=json.createObjectNode().put("submissionId","s").put("sourceType","CUSTOM");
        var body=json.createObjectNode().put("conversationId","c").put("text","提示").put("hintLevel",1);
        var cases=json.createArrayNode();
        cases.addObject().put("comparisonEligible",true).put("expected","private-value");
        when(contexts.resolve("u",sub)).thenReturn(new Contexts.Binding(null,cases,null));
        when(runner.available()).thenReturn(true);
        when(model.available()).thenReturn(true);
        when(model.evidenceEnabled()).thenReturn(false);
        var evidence=json.createArrayNode();
        evidence.addObject().put("evidenceId","old");
        var answer=json.createObjectNode();
        answer.putObject("runTests").put("submissionId","s").put("testScope","USER_TESTS");
        var prompt=ArgumentCaptor.forClass(ObjectNode.class);
        when(model.ask(eq("u"),eq("task"),eq("tutor"),anyString(),prompt.capture(),any())).thenReturn(answer);
        var work=service.prepare("u","task",sub,body,evidence);
        assertThatThrownBy(() -> work.run(Instant.now().plusSeconds(2)))
                .isInstanceOfSatisfying(ApiException.class,e -> assertThat(e.code()).isEqualTo("TOOL_BUDGET_EXCEEDED"));
        assertThat(prompt.getValue().path("evidence").isEmpty()).isTrue();
        assertThat(prompt.getValue().has("userCases")).isFalse();
        verifyNoInteractions(store,jobs);
    }
}
