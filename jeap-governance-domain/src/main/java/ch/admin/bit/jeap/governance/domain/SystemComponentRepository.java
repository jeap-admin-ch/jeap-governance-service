package ch.admin.bit.jeap.governance.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Interface to be implemented by a persistence provider to access @{@link SystemComponent}s
 */
public interface SystemComponentRepository {

    Optional<SystemComponent> findByName(String componentName);

    void deleteById(long systemComponentId);

    List<SystemComponentReference> findAllSystemComponentReferences();

    /**
     * @return the IDs of all components of one of the given types, without loading the components
     */
    List<Long> findIdsByTypes(Collection<ComponentType> types);
}
