package org.opendatamesh.platform.pp.devops.activity.services.usecases.executetask;

import org.opendatamesh.platform.pp.devops.activity.entities.Activity;

import java.sql.Timestamp;

interface ExecuteTaskPersistenceOutboundPort {
    Activity findForUpdate(String uuid);

    Activity save(Activity activity);

    /** Sets the follow lease of the task, or clears it with {@code null}. */
    void updateFollowLease(String taskUuid, Timestamp until);
}
