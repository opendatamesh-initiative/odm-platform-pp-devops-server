package org.opendatamesh.platform.pp.devops.executor;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RunFollowRegistryTest {

    /**
     * Scenario: A duplicate Execute Task does not end the follow of the one really following the run
     *   Given Execute Task follows the run of a task
     *   When a duplicate approval runs Execute Task again for that task, and it ends at once
     *   Then the task is still followed until the first Execute Task ends
     */
    @Test
    void whenDuplicateFollowEndsThenTaskIsStillFollowed() {
        RunFollowRegistry registry = new RunFollowRegistry();

        registry.followStarted("task");
        registry.followStarted("task");
        registry.followEnded("task");

        assertThat(registry.isFollowed("task")).isTrue();
        registry.followEnded("task");
        assertThat(registry.isFollowed("task")).isFalse();
    }

    @Test
    void whenFollowEndsWithoutStartThenNothingIsFollowed() {
        RunFollowRegistry registry = new RunFollowRegistry();

        registry.followEnded("task");

        assertThat(registry.isFollowed("task")).isFalse();
    }
}
