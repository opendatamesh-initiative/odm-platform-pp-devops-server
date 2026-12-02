package org.opendatamesh.platform.pp.devops.activity.entities;

import com.fasterxml.jackson.databind.JsonNode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.opendatamesh.platform.pp.devops.utils.entities.VersionedEntity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "activities_tasks")
public class Task extends VersionedEntity {

    @Id
    @Column(name = "uuid", length = 36)
    @GeneratedValue(strategy = GenerationType.UUID)
    private String uuid;

    @Column(name = "activity_uuid", insertable = false, updatable = false, length = 36)
    private String activityUuid;

    @ManyToOne(optional = false)
    @JoinColumn(name = "activity_uuid", nullable = false)
    private Activity activity;

    @Column(name = "name", length = 255)
    private String name;

    @Column(name = "description", columnDefinition = "text")
    private String description;

    @Column(name = "sort_order")
    private Integer sortOrder;

    @Column(name = "status", length = 255)
    @Enumerated(EnumType.STRING)
    private ExecutionStatus status;

    @Column(name = "provider_run_id", length = 255)
    private String providerRunId;

    @Column(name = "started_at")
    private Timestamp startedAt;

    @Column(name = "finished_at")
    private Timestamp finishedAt;

    /**
     * When DevOps's polling of this full-control task's run expires. While it is in the future, a DevOps instance
     * is polling the run's status and will record its outcome. The poller pushes it forward before every status
     * read and clears it when it stops polling; a past or empty value means nobody is polling the run.
     */
    @Column(name = "run_polling_expires_at")
    private Timestamp runPollingExpiresAt;

    @Column(name = "executor_name", length = 255)
    private String executorName;

    @Column(name = "executor_parameters", columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    private JsonNode executorParameters;

    @Column(name = "pipeline_parameters", columnDefinition = "text")
    private String pipelineParameters;

    @OneToMany(mappedBy = "task", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<TaskLog> logs = new ArrayList<>();

    @OneToMany(mappedBy = "task", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<TaskResult> results = new ArrayList<>();

    public String getUuid() {
        return uuid;
    }

    public void setUuid(String uuid) {
        this.uuid = uuid;
    }

    public String getActivityUuid() {
        return activityUuid;
    }

    public void setActivityUuid(String activityUuid) {
        this.activityUuid = activityUuid;
    }

    public Activity getActivity() {
        return activity;
    }

    public void setActivity(Activity activity) {
        this.activity = activity;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }

    public ExecutionStatus getStatus() {
        return status;
    }

    public void setStatus(ExecutionStatus status) {
        this.status = status;
    }

    public String getProviderRunId() {
        return providerRunId;
    }

    public void setProviderRunId(String providerRunId) {
        this.providerRunId = providerRunId;
    }

    public Timestamp getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Timestamp startedAt) {
        this.startedAt = startedAt;
    }

    public Timestamp getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Timestamp finishedAt) {
        this.finishedAt = finishedAt;
    }

    public Timestamp getRunPollingExpiresAt() {
        return runPollingExpiresAt;
    }

    public void setRunPollingExpiresAt(Timestamp runPollingExpiresAt) {
        this.runPollingExpiresAt = runPollingExpiresAt;
    }

    public String getExecutorName() {
        return executorName;
    }

    public void setExecutorName(String executorName) {
        this.executorName = executorName;
    }

    public JsonNode getExecutorParameters() {
        return executorParameters;
    }

    public void setExecutorParameters(JsonNode executorParameters) {
        this.executorParameters = executorParameters;
    }

    public String getPipelineParameters() {
        return pipelineParameters;
    }

    public void setPipelineParameters(String pipelineParameters) {
        this.pipelineParameters = pipelineParameters;
    }

    public List<TaskLog> getLogs() {
        return logs;
    }

    public void setLogs(List<TaskLog> logs) {
        this.logs = logs;
    }

    public List<TaskResult> getResults() {
        return results;
    }

    public void setResults(List<TaskResult> results) {
        this.results = results;
    }
}
