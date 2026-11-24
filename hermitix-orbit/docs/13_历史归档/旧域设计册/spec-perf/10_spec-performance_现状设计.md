# 10 · spec-performance 现状设计（spec-perf 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（118 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{projectSlug}/{workType}/scenarios` | scenario:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios` | scenario:create |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}` | scenario:edit |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}` | scenario:delete |
| GET | `/api/v1/projects/{projectSlug}/{workType}/test-purposes` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/test-purposes` | scenario:manage |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/test-purposes/{id}` | scenario:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/test-purposes/{id}` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/test-purposes/import` | scenario:manage |
| GET | `/api/v1/global-test-purposes` | scenario:view |
| POST | `/api/v1/global-test-purposes` | purpose:manage:platform |
| PUT | `/api/v1/global-test-purposes/{id}` | purpose:manage:platform |
| DELETE | `/api/v1/global-test-purposes/{id}` | purpose:manage:platform |
| GET | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/files` | scenario:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/files` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/files` | scenario:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/files/{fileId}` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/files/{fileId}/content` | scenario:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/files/{fileId}/content` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/files/{fileId}/activate` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/files/{fileId}/rename` | scenario:manage |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/files/state` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/files/copy` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/parse-jmx` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/perf-settings` | scenario:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/perf-settings` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/start` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/duplicate` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/executions` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/executions/{id}/stop` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/executions/conclusion` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/executions/conclusion/auto` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/iterations` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/executions/iteration` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/env` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/env` | scenario:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/env/{envId}` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/script` | scenario:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/script` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/script/commit` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/script/save-as` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/script/element` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/script/element/ops` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/script/versions` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/script/versions/{vid}/restore` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/thread-groups` | scenario:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/thread-groups` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/thread-groups` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/perf-scenes` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/perf-scenes` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/perf-scenes/{id}` | scenario:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/perf-scenes/{id}` | scenario:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/perf-scenes/{id}` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/perf-plans` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/perf-plans` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/perf-plans/{id}` | scenario:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/perf-plans/{id}` | scenario:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/perf-plans/{id}` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/perf-plans/{id}/run` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/perf-plans/{id}/runs` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/debug-script` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/script-tree` | scenario:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/group-pressures` | scenario:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/group-pressures` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/advanced` | scenario:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/advanced` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/survey/fields` | scenario:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/survey/fields` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/surveys` | scenario:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/surveys/{id}` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/surveys` | scenario:manage |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/surveys/{id}` | scenario:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/surveys/{id}` | scenario:manage |
| POST | `/api/v1/projects/{projectSlug}/{workType}/surveys/{id}/parse` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/executions/{id}/report` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/executions/{id}/report` | executor:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/executions/{id}/export` | scenario:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/executions/{id}/settings` | scenario:view |
| GET | `/api/v1/projects/{projectSlug}/{workType}/executions/{id}/report-doc` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/executions/{id}/report-doc` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/executions/{id}/tuning-report` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/executions/{id}/tuning-report` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/report-templates` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/report-templates` | scenario:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/report-templates` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/script-checklist` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/script-checklist` | scenario:manage |
| POST | `/api/v1/executions/claim` | executor:manage |
| POST | `/api/v1/executions/{id}/progress` | executor:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/run-config` | scenario:view |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/scenarios/{id}/run-config` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/monitor-topology` | scenario:view |
| POST | `/api/v1/projects/{projectSlug}/{workType}/monitor-topology` | scenario:manage |
| PUT | `/api/v1/projects/{projectSlug}/{workType}/monitor-topology/{id}` | scenario:manage |
| DELETE | `/api/v1/projects/{projectSlug}/{workType}/monitor-topology/{id}` | scenario:manage |
| GET | `/api/v1/projects/{projectSlug}/{workType}/executions/{id}/repro-steps` | scenario:view |
| GET | `/api/v1/perf-engines/catalog` | engine:view |
| POST | `/api/v1/perf-engines/catalog` | engine:manage:platform |
| PUT | `/api/v1/perf-engines/catalog/{id}` | engine:manage:platform |
| GET | `/api/v1/perf-engines/{id}/components` | engine:view |
| PUT | `/api/v1/perf-engines/{id}/components` | engine:manage:platform |
| DELETE | `/api/v1/perf-engines/catalog/{id}` | engine:manage:platform |
| GET | `/api/v1/perf-engines/components` | engine:view |
| PUT | `/api/v1/perf-engines/components` | engine:manage:platform |
| GET | `/api/v1/perf-engines` | engine:view |
| POST | `/api/v1/perf-engines` | engine:manage:platform |
| DELETE | `/api/v1/perf-engines/{id}` | engine:manage:platform |
| GET | `/api/v1/perf-engines/{id}/download` | engine:view |
| GET | `/api/v1/engines` | engine:view |
| POST | `/api/v1/engines` | engine:manage:platform |
| PUT | `/api/v1/engines/{id}` | engine:manage:platform |
| DELETE | `/api/v1/engines/{id}` | engine:manage:platform |
| GET | `/api/v1/engine-packs` | engine:view |
| POST | `/api/v1/engine-packs` | engine:manage:platform |
| DELETE | `/api/v1/engine-packs/{id}` | engine:manage:platform |
| GET | `/api/v1/engine-packs/{id}/download` | engine:view |
| GET | `/api/v1/public/engine-packs/{token}` | 匿名 |

## 二、表结构（52 张表）

- `perf_scenario`
- `perf_test_purpose`
- `perf_scenario_file`
- `perf_execution`
- `perf_scenario_env`
- `perf_script_version`
- `perf_scenario_active_script`
- `perf_scenario_script_draft`
- `perf_thread_group`
- `perf_execution_group`
- `perf_execution_option`
- `perf_plan`
- `perf_plan_group`
- `perf_plan_step`
- `perf_orch_scene`
- `perf_plan_run`
- `perf_group_pressure`
- `perf_plan_step_group`
- `perf_report`
- `perf_report_sampler`
- `perf_report_error`
- `perf_report_log`
- `perf_report_series`
- `perf_report_doc`
- `perf_tuning_report`
- `perf_report_template`
- `perf_script_check`
- `perf_scenario_advanced`
- `perf_scenario_log`
- `perf_domain_binding`
- `perf_csv_dataset`
- `perf_variable`
- `perf_monitor_topology`
- `perf_file_state`
- `perf_execution_conclusion`
- `perf_execution_iteration`
- `perf_execution_node`
- `perf_group_pressure_ext`
- `perf_scenario_run_ext`
- `perf_pool_cursor`
- `perf_scenario_pool_ref`
- `perf_scenario_result_sink`
- `perf_scenario_engine`
- `perf_engine`
- `perf_engine_pack`
- `engine_registry`
- `engine_pack`
- `perf_survey_field`
- `perf_survey`
- `perf_survey_item`
- `perf_survey_rule`
- `deploy_component`

## 三、前端页面（35 页）

- `AdvancedTab.tsx`
- `CapabilityOverride.tsx`
- `DeployConfig.tsx`
- `EngineVersionPicker.tsx`
- `FunctionHelper.tsx`
- `JmxElementPanel.tsx`
- `ListenerWhitelist.tsx`
- `PerfEngineCatalog.tsx`
- `PerfEngineComponents.tsx`
- `PerfEnginePacks.tsx`
- `PerfMonitors.tsx`
- `PerfPlanEditor.tsx`
- `PerfPlans.tsx`
- `PerfPools.tsx`
- `PerfPurposeDrawer.tsx`
- `PerfRecordDetail.tsx`
- `PerfRecords.tsx`
- `PerfReportTemplates.tsx`
- `PerfScenarioEditor.tsx`
- `PerfScenarios.tsx`
- `PerfSceneEditor.tsx`
- `PerfScenes.tsx`
- `PerfSurveyEdit.tsx`
- `PerfSurveys.tsx`
- `PerfTrendChart.tsx`
- `PerfWorkbench.tsx`
- `ScenarioEnvVars.tsx`
- `ScenarioFilePickers.tsx`
- `SceneField.tsx`
- `SceneTab.tsx`
- `ScriptEditorModal.tsx`
- `ScriptEditorOptions.tsx`
- `scenarioModel.tsx`
- `useScenarioFiles.tsx`
- `useScriptEditor.tsx`
