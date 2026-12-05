package cn.edu.smartcoding.backend.session;

import jakarta.validation.constraints.NotBlank;

public record CreateSessionRequest(@NotBlank(message = "显示名称不能为空") String displayName) {}
