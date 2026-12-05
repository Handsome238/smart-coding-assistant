package cn.edu.smartcoding.backend.tutor;

import cn.edu.smartcoding.backend.common.ApiException;
import org.springframework.stereotype.Component;

/** No API key or network request is needed to start the initial framework. */
@Component
public class DisabledModelGateway implements ModelGateway {
    @Override
    public String generate(ModelRequest request) {
        throw new ApiException(403, "FEATURE_DISABLED", "模型辅导尚未接入");
    }
}
