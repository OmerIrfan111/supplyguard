package io.supplyguard.analyzer;

import io.supplyguard.core.Advisory;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.ServiceException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** A source of vulnerability advisories. Implementations must be safe for use by many threads. */
public interface AdvisorySource {
    /**
     * Fetches advisories published or changed since a moment.
     *
     * @param since the earliest change wanted
     * @return every matching advisory the source holds, in no particular order
     * @throws ServiceException if the source cannot be read completely
     * @requires since is not null
     * @ensures every returned advisory was updated at or after since
     */
    List<Advisory> fetchChanges(Instant since);

    /**
     * Finds advisories that name any of the given packages.
     *
     * @param dependencies packages in use
     * @return advisories for those package names, whether or not the version is affected
     * @throws ServiceException if the source cannot be read completely
     * @requires dependencies and its elements are not null
     * @ensures dependencies is not modified
     */
    List<Advisory> query(Collection<Dependency> dependencies);
}
