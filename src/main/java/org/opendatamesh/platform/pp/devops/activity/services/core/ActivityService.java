package org.opendatamesh.platform.pp.devops.activity.services.core;

import java.sql.Timestamp;

import org.opendatamesh.platform.pp.devops.activity.entities.Activity;
import org.opendatamesh.platform.pp.devops.rest.v2.resources.activity.ActivityRes;
import org.opendatamesh.platform.pp.devops.rest.v2.resources.activity.ActivitySearchOptions;
import org.opendatamesh.platform.pp.devops.utils.services.GenericMappedAndFilteredCrudService;

public interface ActivityService extends GenericMappedAndFilteredCrudService<ActivitySearchOptions, ActivityRes, Activity, String> {

    /**
     * Sets when the polling of a task's run expires, or clears it with {@code null}. Runs in the caller's transaction.
     */
    void updateTaskRunPollingExpiry(String taskUuid, Timestamp until);
}
