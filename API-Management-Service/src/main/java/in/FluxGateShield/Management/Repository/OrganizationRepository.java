package in.FluxGateShield.Management.Repository;

import in.FluxGateShield.Management.Entity.Organization;
import in.FluxGateShield.Management.Entity.OrganizationStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface OrganizationRepository extends JpaRepository<Organization, Long> {

    boolean existsByNameIgnoreCase(String name);

    boolean existsBySlugIgnoreCase(String slug);

    List<Organization> findAllByStatusNot(OrganizationStatus deleted);

    Optional<Organization> findByIdAndStatusNot(Long id , OrganizationStatus status);
}
