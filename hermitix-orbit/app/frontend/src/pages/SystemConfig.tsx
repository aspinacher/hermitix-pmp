import { useEffect, useMemo, useState } from 'react'
import { Button, Card, Col, Empty, Form, Input, Row, Select, Space, Switch, Tabs, Tag, Typography, Upload, message } from 'antd'
import { SearchOutlined, UploadOutlined } from '@ant-design/icons'
import { http } from '../api/http'
import { setMarkdownEngine, DEFAULT_ENGINE, MARKDOWN_ENGINES, showError } from '@hermitix-orbit/plugin-ui'
import { SECTIONS, IANA_TIMEZONES, DATE_FORMATS, MAX_LOGO_BYTES, REGISTRATION_KEY, type Field } from './configSections'


export default function SystemConfig() {
  const [form] = Form.useForm<Record<string, string>>()
  const [loading, setLoading] = useState(true)
  const [saving, setSaving] = useState(false)
  const [logo, setLogo] = useState('')
  /** 配置搜索（C2）：非空时把命中项**跨分组平铺**展示，免去在 12 个页签里翻找。 */
  const [keyword, setKeyword] = useState('')

  /** 命中项（按分组归拢）：按键名 / 标签 / 帮助文本 / 分组名模糊匹配。 */
  const matchedSections = useMemo(() => {
    const text = keyword.trim().toLowerCase()
    if (!text) {
      return []
    }
    return SECTIONS
      .map((section) => ({
        section,
        fields: section.fields.filter((field) =>
          `${field.key} ${field.label} ${field.help ?? ''} ${section.title}`.toLowerCase().includes(text)),
      }))
      .filter((group) => group.fields.length > 0)
  }, [keyword])

  useEffect(() => {
    http
      .get<Record<string, string>>('/api/v1/system/config')
      .then((config) => {
        // 开关类在库里存字符串 'true'/'false'；这里原样塞进表单，渲染时再转成布尔
        form.setFieldsValue(config)
        setLogo(config['system.logo'] ?? '')
        setMarkdownEngine(config['editor.engine'] ?? DEFAULT_ENGINE)
      })
      .catch((cause) => showError(cause))
      .finally(() => setLoading(false))
  }, [form])

  /** 上传本地图片 → 读成 data URL 填入表单（不真正上传，故 beforeUpload 返回 false） */
  function beforeUpload(file: File) {
    if (!file.type.startsWith('image/')) {
      message.error('请选择图片文件')
      return Upload.LIST_IGNORE
    }
    if (file.size > MAX_LOGO_BYTES) {
      message.error('Logo 图片请小于 200KB')
      return Upload.LIST_IGNORE
    }
    const reader = new FileReader()
    reader.onload = () => {
      const dataUrl = reader.result as string
      form.setFieldValue('system.logo', dataUrl)
      setLogo(dataUrl)
    }
    reader.readAsDataURL(file)
    return false
  }

  async function save(values: Record<string, string>) {
    setSaving(true)
    try {
      await http.put('/api/v1/system/config', values)
      // 编辑器引擎切换即时生效（免刷新）
      setMarkdownEngine(values['editor.engine'] ?? DEFAULT_ENGINE)
      message.success('基础配置已保存')
      if (SECTIONS.some((section) => section.fields.some((field) => field.restart))) {
        message.info('存储 / 缓存等关联组件地址将在**重启应用**后生效')
      }
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  /** 字段标签：标了「重启生效」的项，标签后带一个橙色小标（比单列一行提示更省版面）。 */
  function fieldLabel(field: Field) {
    return field.restart
      ? <Space size={6}>{field.label}<Tag color="orange" style={{ marginInlineStart: 0 }}>重启生效</Tag></Space>
      : field.label
  }

  /** 一个配置项渲染成对应控件（开关按字符串 'true'/'false' 存取） */
  function renderField(field: Field) {
    if (field.type === 'logo') {
      return (
        <Form.Item key={field.key} label={fieldLabel(field)} extra={field.help}>
          <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
            {logo && (
              <img src={logo} alt="logo"
                style={{ height: 40, maxWidth: 160, objectFit: 'contain', border: '1px solid #f0f0f0', padding: 4 }} />
            )}
            <Space.Compact style={{ width: '100%' }}>
              <Form.Item name={field.key} noStyle>
                <Input placeholder="https://.../logo.svg（留空用内置默认）" allowClear
                  onChange={(event) => setLogo(event.target.value)} />
              </Form.Item>
              <Upload beforeUpload={beforeUpload} showUploadList={false} accept="image/*">
                <Button icon={<UploadOutlined />}>上传</Button>
              </Upload>
            </Space.Compact>
          </Space>
        </Form.Item>
      )
    }
    if (field.type === 'switch') {
      return (
        <Form.Item key={field.key} name={field.key} label={fieldLabel(field)} extra={field.help}
          valuePropName="checked"
          getValueProps={(value) => ({ checked: value === true || value === 'true' })}
          normalize={(value) => (value ? 'true' : 'false')}>
          <Switch checkedChildren="开" unCheckedChildren="关" />
        </Form.Item>
      )
    }
    if (field.type === 'select') {
      return (
        <Form.Item key={field.key} name={field.key} label={fieldLabel(field)} extra={field.help}>
          <Select id={field.key} options={field.options} allowClear={false}
            placeholder={field.placeholder} />
        </Form.Item>
      )
    }
    return (
      <Form.Item key={field.key} name={field.key} label={fieldLabel(field)} extra={field.help}>
        {field.type === 'password'
          ? <Input.Password id={field.key} placeholder={field.placeholder} allowClear />
          : <Input id={field.key} placeholder={field.placeholder} allowClear />}
      </Form.Item>
    )
  }

  return (
    <Card
      title="基础配置"
      loading={loading}
      extra={<Space>
        <Input allowClear prefix={<SearchOutlined />} placeholder="搜索配置项（键名 / 标签 / 说明）"
          style={{ width: 260 }} value={keyword} onChange={(event) => setKeyword(event.target.value)} />
        <Button type="primary" loading={saving} onClick={() => form.submit()}>保存</Button>
      </Space>}
    >
      <Form form={form} layout="vertical" onFinish={save}>
        {keyword.trim() ? (
          matchedSections.length === 0 ? (
            <Empty image={null} description={`没有匹配「${keyword}」的配置项`} style={{ padding: 32 }} />
          ) : (
            <Space orientation="vertical" size={20} style={{ display: 'flex' }}>
              {matchedSections.map(({ section, fields }) => (
                <div key={section.key}>
                  <Typography.Text strong>{section.title}</Typography.Text>
                  <Row gutter={[24, 0]} style={{ marginTop: 8 }}>
                    {fields.map((field) => (
                      <Col key={field.key} xs={24} md={12} xl={8}>{renderField(field)}</Col>
                    ))}
                  </Row>
                </div>
              ))}
            </Space>
          )
        ) : (
          <Tabs
            items={SECTIONS.map((section) => ({
              key: section.key,
              label: section.title,
              children: (
                <div>
                  {section.note && (
                    <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginBottom: 16 }}>
                      {section.note}
                    </Typography.Paragraph>
                  )}
                  {/* 响应式栅格：宽屏一行 2–3 列，不再挤成一竖条 */}
                  <Row gutter={[24, 0]}>
                    {section.fields.map((field) => (
                      <Col key={field.key} xs={24} md={12} xl={8}>
                        {renderField(field)}
                      </Col>
                    ))}
                  </Row>
                </div>
              ),
            }))}
          />
        )}
      </Form>
      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
        留空即用内置默认值。多数配置保存后即时生效；标「重启生效」的改完请重启应用。
      </Typography.Text>
    </Card>
  )
}
