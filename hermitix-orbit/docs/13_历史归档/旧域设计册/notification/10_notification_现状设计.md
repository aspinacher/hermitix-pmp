# 10 · notification 现状设计（notification 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（12 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/projects/{slug}/{workType}/msg/entries` | 登录 |
| POST | `/api/v1/projects/{slug}/{workType}/msg/entries` | msg:create |
| GET | `/api/v1/projects/{slug}/{workType}/msg/entries/{id}` | 登录 |
| POST | `/api/v1/projects/{slug}/{workType}/msg/channels` | msg:create |
| GET | `/api/v1/notification-channels` | notification:view |
| GET | `/api/v1/notification-channels/records` | notification:view |
| GET | `/api/v1/notification-events` | notification:view |
| GET | `/api/v1/notification-channels/{id}` | notification:view |
| POST | `/api/v1/notification-channels` | notification:create |
| PUT | `/api/v1/notification-channels/{id}` | notification:edit |
| DELETE | `/api/v1/notification-channels/{id}` | notification:delete |
| POST | `/api/v1/notification-channels/{id}/test` | notification:manage |

## 二、表结构（5 张表）

- `notification_channel`
- `notification_record`
- `notification_rule`
- `msg_channel`
- `msg_entry`

## 三、前端页面（3 页）

- `ChannelList.tsx`
- `ChannelRecordsDrawer.tsx`
- `MsgSession.tsx`
