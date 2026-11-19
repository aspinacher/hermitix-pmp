// hermitix-seed 前端（零依赖，内网可用）：选脚本 → 看字段 → 改参数 → 预览 → 运行 → 取产物
const $ = (id) => document.getElementById(id);
let currentScript = null;
let generatorSpecs = null;   // 生成器参数自描述缓存

async function api(path, options) {
    const res = await fetch(path, options);
    const text = await res.text();
    let data;
    try {
        data = JSON.parse(text);
    } catch (e) {
        data = { error: text };
    }
    if (!res.ok) {
        throw new Error(data.error || ('HTTP ' + res.status));
    }
    return data;
}

function showError(err) {
    console.error(err);
    alert('操作失败：' + err.message);
}

// ---- 脚本 ----

async function loadHealth() {
    const health = await api('/api/health');
    $('workspace').textContent = '工作区：' + health.workspace;
}

async function loadScripts() {
    const data = await api('/api/scripts');
    const list = $('scriptList');
    list.innerHTML = '';
    if (!data.scripts.length) {
        const li = document.createElement('li');
        li.className = 'static muted';
        li.textContent = '工作区里没有 .groovy 脚本';
        list.appendChild(li);
        return;
    }
    for (const name of data.scripts) {
        const li = document.createElement('li');
        li.textContent = name;
        li.onclick = () => selectScript(name, li);
        list.appendChild(li);
    }
}

async function selectScript(name, item) {
    currentScript = name;
    document.querySelectorAll('#scriptList li').forEach((el) => el.classList.remove('active'));
    if (item) {
        item.classList.add('active');
    }

    const detail = await api('/api/scripts?name=' + encodeURIComponent(name));
    const box = $('scriptDetail');
    box.classList.remove('muted');
    box.innerHTML = '';

    // 字段级表格：一行一个字段，点一行可编辑它的参数
    const table = document.createElement('table');
    table.innerHTML = '<tr><th>实体</th><th>字段</th><th>类型</th><th>参数</th><th>关联</th></tr>';
    for (const entity of detail.entities) {
        for (const field of entity.fields) {
            const row = document.createElement('tr');
            row.className = 'fieldRow';
            row.innerHTML = `<td>${entity.name}</td><td>${field.name}</td><td>${field.type}</td>` +
                `<td class="muted">点击编辑</td><td></td>`;
            row.onclick = () => editField(entity.name, field.name);
            table.appendChild(row);
        }
    }
    box.appendChild(table);

    const select = $('entitySelect');
    select.innerHTML = '';
    for (const entity of detail.entities) {
        const option = document.createElement('option');
        option.value = entity.name;
        option.textContent = entity.name;
        select.appendChild(option);
    }
    $('previewBtn').disabled = false;
    $('runBtn').disabled = false;
    $('paramEditor').textContent = '点击上方字段表格里的一行，即可编辑它的参数';
    $('paramEditor').className = 'muted';
}

// ---- 字段参数编辑 ----

async function loadGeneratorSpecs() {
    if (generatorSpecs === null) {
        generatorSpecs = (await api('/api/generators')).generators;
    }
    return generatorSpecs;
}

async function editField(entity, field) {
    const specs = await loadGeneratorSpecs();
    const current = await api('/api/params?script=' + encodeURIComponent(currentScript) +
        '&entity=' + encodeURIComponent(entity) + '&field=' + encodeURIComponent(field));

    const type = current.params.type;
    const declared = specs.find((s) => s.type === type);
    const editor = $('paramEditor');
    editor.className = '';
    editor.innerHTML = '';

    const title = document.createElement('div');
    title.innerHTML = `字段 <b>${field}</b>（类型 <code>${type}</code>` +
        `${declared && declared.label !== type ? ' · ' + declared.label : ''}）`;
    editor.appendChild(title);

    const form = document.createElement('div');
    form.className = 'row';
    const inputs = {};
    const fields = (declared && declared.params) || [];
    if (!fields.length) {
        const hint = document.createElement('span');
        hint.className = 'muted';
        hint.textContent = '该字段类型未声明可配置参数';
        form.appendChild(hint);
    }
    for (const spec of fields) {
        const label = document.createElement('label');
        label.textContent = spec.label + ' ';
        const input = document.createElement('input');
        const value = current.params[spec.key];
        input.value = value === undefined || value === null ? (spec.default ?? '') : value;
        inputs[spec.key] = input;
        label.appendChild(input);
        form.appendChild(label);
    }
    editor.appendChild(form);

    const save = document.createElement('button');
    save.className = 'primary';
    save.textContent = '保存（写回脚本）';
    save.onclick = () => saveParams(entity, field, inputs).catch(showError);
    editor.appendChild(save);
}

async function saveParams(entity, field, inputs) {
    for (const [key, input] of Object.entries(inputs)) {
        const query = new URLSearchParams({
            script: currentScript, entity: entity, field: field, key: key, value: input.value,
        });
        await api('/api/params?' + query, { method: 'POST' });
    }
    // 重新载入脚本详情，反映回写后的参数
    await selectScript(currentScript, document.querySelector('#scriptList li.active'));
    $('paramEditor').textContent = `字段 ${field} 的参数已写回脚本`;
}

// ---- 预览 ----

function ruler(width, starts) {
    let digits = '';
    let marks = '';
    for (let i = 0; i < width; i++) {
        digits += String(i % 10);
        marks += starts.includes(i) ? '|' : ' ';
    }
    return digits + '\n' + marks;
}

async function preview() {
    if (!currentScript) return;
    const query = new URLSearchParams({
        script: currentScript,
        entity: $('entitySelect').value,
        rows: $('rows').value,
        seed: $('seed').value,
    });
    const data = await api('/api/preview?' + query, { method: 'POST' });

    const out = [];
    out.push(`实体：${data.entity}（共 ${data.totalRows} 行）`);
    if (data.width > 0) {
        out.push(`定长输出：宽 ${data.width} 字节，列起始 ${JSON.stringify(data.columnStarts)}`);
        out.push(ruler(data.width, data.columnStarts));
    }
    out.push('');
    data.lines.forEach((line, i) => out.push(`#${i + 1}  ${line}`));
    $('preview').textContent = out.join('\n');
}

// ---- 运行 ----

async function run() {
    if (!currentScript) return;
    const query = new URLSearchParams({ script: currentScript, seed: $('seed').value });
    const data = await api('/api/runs?' + query, { method: 'POST' });

    $('runResult').classList.remove('muted');
    $('runResult').innerHTML =
        `批次目录：<code>${data.batchDir}</code><br>运行 ID：${data.runId}<br>产出 ${data.files.length} 个文件`;
    await listArtifacts(data.batchDir);
}

async function listArtifacts(dir) {
    const data = await api('/api/artifacts?dir=' + encodeURIComponent(dir));
    const list = $('artifacts');
    list.innerHTML = '';
    for (const file of data.files) {
        const li = document.createElement('li');
        li.className = 'static';
        const link = document.createElement('a');
        link.href = '/api/artifacts?dir=' + encodeURIComponent(dir) + '&file=' + encodeURIComponent(file.name);
        link.textContent = `${file.name}（${file.bytes} 字节）`;
        li.appendChild(link);
        list.appendChild(li);
    }
}

// ---- 插件 ----

async function loadPlugins(reload) {
    const data = await api('/api/plugins', { method: reload ? 'POST' : 'GET' });
    if (reload) {
        generatorSpecs = null;   // 插件可能带来新生成器，清缓存
    }
    const list = $('pluginList');
    list.innerHTML = '';
    if (!data.plugins.length) {
        const li = document.createElement('li');
        li.className = 'static muted';
        li.textContent = '未加载插件';
        list.appendChild(li);
    }
    for (const plugin of data.plugins) {
        const li = document.createElement('li');
        li.className = 'static';
        li.textContent = `${plugin.name} ${plugin.version}（注册 ${plugin.registered} 项，来源 ${plugin.sha256.slice(0, 12)}…）`;
        list.appendChild(li);
    }
    for (const skipped of data.skipped) {
        const li = document.createElement('li');
        li.className = 'static muted';
        li.textContent = '已跳过：' + skipped;
        list.appendChild(li);
    }
}

// ---- 启动 ----

window.addEventListener('DOMContentLoaded', () => {
    loadHealth().catch(showError);
    loadScripts().catch(showError);
    loadPlugins(false).catch(showError);
    loadGeneratorSpecs().catch(showError);
    $('previewBtn').onclick = () => preview().catch(showError);
    $('runBtn').onclick = () => run().catch(showError);
    $('reloadBtn').onclick = () => loadPlugins(true).catch(showError);
});
