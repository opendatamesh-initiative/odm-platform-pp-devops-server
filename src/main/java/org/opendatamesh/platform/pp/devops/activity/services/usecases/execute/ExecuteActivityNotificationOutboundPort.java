package org.opendatamesh.platform.pp.devops.activity.services.usecases.execute;

import org.opendatamesh.platform.pp.devops.activity.entities.Activity;

interface ExecuteActivityNotificationOutboundPort {
    void emitActivityExecutionRequested(Activity activity);

    /**
     * Whether Notification may have received the event although the emit failed (sent with no answer, or an
     * answer that broke off or could not be read). An error answer, or a request never sent, is false.
     */
    boolean mayHaveBeenReceived(RuntimeException emitFailure);
}
