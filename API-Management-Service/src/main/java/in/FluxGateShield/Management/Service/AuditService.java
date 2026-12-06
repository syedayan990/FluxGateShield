package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.Entity.ControlPlaneAuditRecord;
import in.FluxGateShield.Management.Entity.Organization;
import in.FluxGateShield.Management.Repository.ControlPlaneAuditRecordRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Service
public class AuditService {

    private final ControlPlaneAuditRecordRepository controlPlaneAuditRecordRepository;

    public AuditService(ControlPlaneAuditRecordRepository controlPlaneAuditRecordRepository) {
        this.controlPlaneAuditRecordRepository = controlPlaneAuditRecordRepository;
    }

    public void record(Organization organization, String action,
                       String resourceType, String resourceId,
                       Long startedAt, String details) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        String actor = authentication == null ? "system" : authentication.getName();

        ControlPlaneAuditRecord controlPlaneAuditRecord = new ControlPlaneAuditRecord();
        controlPlaneAuditRecord.setOrganization(organization);
        controlPlaneAuditRecord.setActor(actor);
        controlPlaneAuditRecord.setAction(action);
        controlPlaneAuditRecord.setResourceType(resourceType);
        controlPlaneAuditRecord.setResourceId(resourceId);
        controlPlaneAuditRecord.setCorrelationId(getCorrelationId());
        controlPlaneAuditRecord.setDurationMs((System.nanoTime() - startedAt) / 1000000);
        controlPlaneAuditRecord.setResult("success");
        controlPlaneAuditRecord.setDetails(details);
        // BUG FIX: the record was built but never saved (and created_at is NOT NULL),
        // so the "Audit log" page always stayed empty.
        controlPlaneAuditRecord.setCreatedAt(LocalDateTime.now());
        controlPlaneAuditRecordRepository.save(controlPlaneAuditRecord);
    }

    public String getCorrelationId() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof
                ServletRequestAttributes)) {
            return null;
        }
        HttpServletRequest request = ((ServletRequestAttributes)
                RequestContextHolder.getRequestAttributes()).getRequest();
        return request.getHeader("X-correlation-Id");

    }
}
