package cn.edu.smartcoding.backend.tutor;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.springframework.ai.chat.messages.*;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.*;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class SpringModelGateway implements ModelGateway {
    private final OpenAiChatModel model;
    private final String extraction;
    private final String tutor;
    private final String version;
    private final String name;
    private final boolean evidenceEnabled;

    public SpringModelGateway(@Value("${app.model.enabled:false}") boolean enabled,
                              @Value("${app.model.base-url:}") String url,
                              @Value("${app.model.api-key:}") String key,
                              @Value("${app.model.name:}") String name,
                              @Value("${app.model.prompt-version:v0}") String version,
                              @Value("${app.model.evidence-enabled:true}") boolean evidenceEnabled) throws java.io.IOException {
        if (!version.matches("v[0-3]")) throw new IllegalArgumentException("MODEL_PROMPT_VERSION must be v0..v3");
        this.version=version;
        this.name=name;
        this.evidenceEnabled=evidenceEnabled;
        extraction=load("extraction",version);
        tutor=load("tutor",version);
        if (!enabled || url.isBlank() || key.isBlank() || name.isBlank()) {
            model=null;
            return;
        }
        var requestFactory = new JdkClientHttpRequestFactory();
        requestFactory.setReadTimeout(Duration.ofSeconds(55));
        var api = OpenAiApi.builder().baseUrl(url).apiKey(key)
                .restClientBuilder(RestClient.builder().requestFactory(requestFactory)).build();
        model = OpenAiChatModel.builder().openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder().model(name).build())
                .retryTemplate(RetryTemplate.builder().maxAttempts(1).build()).build();
    }
    public boolean available() { return model!=null; }
    private static String load(String operation,String version) throws java.io.IOException {
        String path="prompts/"+operation+"/"+version+".md";
        String content=new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        if (content.isBlank()) throw new IllegalArgumentException("Empty prompt: "+path);
        return content;
    }
    public String promptVersion() { return version; }
    public String modelName() { return name; }
    public boolean evidenceEnabled() { return evidenceEnabled; }
    public Generation generate(ModelRequest request) {
        if (!available()) throw unavailable();
        var rules = ("extract".equals(request.operation()) ? extraction : tutor) + "\n" + request.rules();
        try {
            var prompt = new Prompt(List.of(new SystemMessage(rules),new UserMessage(request.prompt())));
            var response=model.call(prompt);
            var metadata=response.getMetadata();
            var usage=metadata.getUsage();
            boolean reported=usage!=null && usage.getNativeUsage()!=null;
            return new Generation(response.getResult().getOutput().getText(),metadata.getModel(),
                    reported ? usage.getPromptTokens() : null, reported ? usage.getCompletionTokens() : null,
                    reported ? usage.getTotalTokens() : null);
        } catch (RuntimeException failure) { throw unavailable(); }
    }
    static ApiException unavailable() { return new ApiException(502,"MODEL_UNAVAILABLE","模型暂不可用，请手动整理或稍后重试",true,List.of()); }
}
