package in.FluxGateShield.Management.Repository;

import in.FluxGateShield.Management.Entity.ApiKey;
import in.FluxGateShield.Management.Entity.ApiKeyStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ApiKeyRepository extends JpaRepository<ApiKey, Long> {

    List<ApiKey> findAllByConsumerIdOrderByCreatedAtDesc(Long consumerId);

    Optional<ApiKey> findByIdAndConsumerId(Long id, Long consumerId);

    long countByConsumerIdAndStatus(Long consumerId, ApiKeyStatus status);

    List<ApiKey> findAllByConsumerIdInAndStatus(Collection<Long> consumerIds, ApiKeyStatus status);

    void deleteAllByConsumerId(Long consumerId);
}
