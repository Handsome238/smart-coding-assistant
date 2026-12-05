package cn.edu.smartcoding.backend.common;

import cn.edu.smartcoding.backend.session.SessionView;
import jakarta.servlet.http.HttpServletRequest;

public final class RequestContext {
    public static final String REQUEST_ID = RequestContext.class.getName() + ".requestId";
    public static final String SESSION = RequestContext.class.getName() + ".session";

    private RequestContext() {}

    public static String id(HttpServletRequest request) {
        return (String) request.getAttribute(REQUEST_ID);
    }

    public static SessionView session(HttpServletRequest request) {
        return (SessionView) request.getAttribute(SESSION);
    }
}
