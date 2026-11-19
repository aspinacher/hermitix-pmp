package com.bb_docs.hermitix.orbit.store;

/**
 * {@code sys_project_iteration} 的 insert 参数载体（可变）：自增 id 经 XML
 * {@code useGeneratedKeys/keyProperty} 回填（record 无 setter，Jdbc3KeyGenerator 写不进）。
 */
public final class ProjectIterationInsert {

    private Long id;
    private Long projectId;
    private String name;
    private String code;
    private String goal;
    private String startDate;
    private String endDate;
    private String status;
    private String createTime;
    private String updateTime;

    public ProjectIterationInsert(Long projectId, String name, String code, String goal,
                                  String startDate, String endDate, String status,
                                  String createTime, String updateTime) {
        this.projectId = projectId;
        this.name = name;
        this.code = code;
        this.goal = goal;
        this.startDate = startDate;
        this.endDate = endDate;
        this.status = status;
        this.createTime = createTime;
        this.updateTime = updateTime;
    }

    public Long id() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long projectId() { return projectId; }
    public void setProjectId(Long projectId) { this.projectId = projectId; }
    public String name() { return name; }
    public void setName(String name) { this.name = name; }
    public String code() { return code; }
    public void setCode(String code) { this.code = code; }
    public String goal() { return goal; }
    public void setGoal(String goal) { this.goal = goal; }
    public String startDate() { return startDate; }
    public void setStartDate(String startDate) { this.startDate = startDate; }
    public String endDate() { return endDate; }
    public void setEndDate(String endDate) { this.endDate = endDate; }
    public String status() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String createTime() { return createTime; }
    public void setCreateTime(String createTime) { this.createTime = createTime; }
    public String updateTime() { return updateTime; }
    public void setUpdateTime(String updateTime) { this.updateTime = updateTime; }
}
