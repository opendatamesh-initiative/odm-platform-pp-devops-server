package org.opendatamesh.platform.pp.devops.executor;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The full-control tasks whose run this DevOps instance is following right now.
 * Cancel uses it to tell a run that will be recorded when it ends from a run nobody follows any more
 * (after a restart, or after the follower stopped on an error), which cancel must then close itself.
 * <p>
 * Registrations are counted: a duplicate approval runs Execute Task again for the same task, and its end
 * must not remove the registration of the Execute Task that is really following the run.
 */
@Component
public class RunFollowRegistry {

    private final Map<String, Integer> followers = new ConcurrentHashMap<>();

    public void followStarted(String taskUuid) {
        followers.merge(taskUuid, 1, Integer::sum);
    }

    public void followEnded(String taskUuid) {
        followers.computeIfPresent(taskUuid, (uuid, count) -> count > 1 ? count - 1 : null);
    }

    public boolean isFollowed(String taskUuid) {
        return followers.containsKey(taskUuid);
    }
}
