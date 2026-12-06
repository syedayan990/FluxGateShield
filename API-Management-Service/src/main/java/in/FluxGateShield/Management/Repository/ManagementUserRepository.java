package in.FluxGateShield.Management.Repository;

import in.FluxGateShield.Management.Entity.ManagementUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ManagementUserRepository extends JpaRepository<ManagementUser, Long> {

    Optional<ManagementUser> findByUsername(String username);

    Optional<ManagementUser> findByOrganizationId(long organizationId);

    boolean existsByUsername(String username);

    /** AUD-8: one lookup on the unique username index per authenticated request. */
    @Query("select new in.FluxGateShield.Management.Repository.UserAuthState(u.enabled, r.name, o.id)"
            + " from ManagementUser u join u.role r left join u.organization o where u.username = :username")
    Optional<UserAuthState> findAuthStateByUsername(@Param("username") String username);
}
