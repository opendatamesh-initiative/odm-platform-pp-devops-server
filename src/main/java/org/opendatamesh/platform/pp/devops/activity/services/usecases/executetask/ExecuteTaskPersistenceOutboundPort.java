package org.opendatamesh.platform.pp.devops.activity.services.usecases.executetask;

import org.opendatamesh.platform.pp.devops.activity.entities.Activity;

import java.sql.Timestamp;

interface ExecuteTaskPersistenceOutboundPort {
    Activity findForUpdate(String uuid);

    Activity save(Activity activity);

    /** Sets when the polling of the task's run expires, or clears it with {@code null}. */
    void updateRunPollingExpiry(String taskUuid, Timestamp until);
}
