package org.mytpu.gateway.academic;

import java.util.concurrent.TimeUnit;

import org.mytpu.gateway.runtime.AuditLog;
import org.mytpu.tool.api.Channel;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile({"academic-mock", "academic-live"})
final class AcademicAudit {
    private final AuditLog audit;

    AcademicAudit(AuditLog audit) {
        this.audit = audit;
    }

    void record(String requestId, String client, Channel channel, String code, long start) {
        if (code == null) {
            write(requestId, client, channel, AuditLog.Outcome.OK, null, start);
            return;
        }
        switch (code) {
            case "academic_unavailable", "identity_unavailable", "academic_timeout" ->
                    write(requestId, client, channel, AuditLog.Outcome.FAILED, code, start);
            case "academic_access_denied", "academic_resource_not_found", "invalid_arguments",
                 "rate_limited", "session_application_mismatch", "session_required" ->
                    write(requestId, client, channel, AuditLog.Outcome.DENIED, code, start);
            default -> write(requestId, client, channel, AuditLog.Outcome.FAILED, "internal_error", start);
        }
    }

    private void write(String requestId, String client, Channel channel, AuditLog.Outcome outcome,
                       String code, long start) {
        audit.recordWithoutUser(requestId, client, channel, AcademicMcpTool.NAME, outcome, code,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }
}
