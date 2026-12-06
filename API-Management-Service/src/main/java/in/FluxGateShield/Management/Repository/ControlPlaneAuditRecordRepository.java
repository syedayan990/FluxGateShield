package in.FluxGateShield.Management.Repository;

import in.FluxGateShield.Management.DTOs.ResponseDto.RouteVersionResponse;
import in.FluxGateShield.Management.Entity.ControlPlaneAuditRecord;
import in.FluxGateShield.Management.Entity.RouteConfigurationVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ControlPlaneAuditRecordRepository extends JpaRepository<ControlPlaneAuditRecord, Long> {

    List<ControlPlaneAuditRecord> findAllByOrganizationIdOrderByCreatedAtDesc(
            Long organizationId
    );
}
