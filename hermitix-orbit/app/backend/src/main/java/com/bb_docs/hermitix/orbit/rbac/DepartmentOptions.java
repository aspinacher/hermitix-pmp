package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

/**
 * 部门可选项（`GET /api/v1/departments/options`）：只回部门名，供「用户表单」的部门下拉用。
 *
 * <p>与「用户检索」同理——看用户 / 改用户的人不一定有部门管理权限，所以这条**只要求登录**，
 * 且只回名字（不含描述等管理信息）。</p>
 */
public class DepartmentOptions implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        return ctx.ok(ctx.db.list(ctx.sql("rbac.departmentOptions.list")));
    }
}
