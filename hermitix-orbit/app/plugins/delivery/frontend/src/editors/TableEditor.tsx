import { Button, Input, Space } from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import type { DocEditorProps } from '../docTypes'

/**
 * 表格编辑器：简单可编辑网格（单元格直接改，加行 / 加列）。正文存 JSON：`{ header: string[], rows: string[][] }`。
 * 不引重型电子表格库——够用即好；要公式 / 合并单元格等再换专业库。
 */
interface TableData { header: string[]; rows: string[][] }

const FALLBACK: TableData = { header: ['列 1', '列 2'], rows: [['', '']] }

function parse(value: string): TableData {
  try {
    const data = JSON.parse(value || '{}')
    const header = Array.isArray(data.header) && data.header.length > 0
      ? data.header.map(String)
      : FALLBACK.header.slice()
    const rows = Array.isArray(data.rows)
      ? data.rows.map((row: unknown) => (Array.isArray(row) ? row.map(String) : []))
      : []
    return { header, rows }
  } catch {
    return { header: FALLBACK.header.slice(), rows: FALLBACK.rows.map((row) => row.slice()) }
  }
}

const CELL: React.CSSProperties = { border: '1px solid #f0f0f0', padding: 4, minWidth: 120 }

export default function TableEditor({ value, onChange, readOnly }: DocEditorProps) {
  const data = parse(value)
  const cols = Math.max(data.header.length, ...data.rows.map((row) => row.length), 1)
  const commit = (next: TableData) => onChange(JSON.stringify(next))

  function padRow(row: string[]): string[] {
    const copy = row.slice()
    while (copy.length < cols) {
      copy.push('')
    }
    return copy
  }
  function setHeader(col: number, text: string) {
    const header = data.header.slice()
    while (header.length < cols) {
      header.push('')
    }
    header[col] = text
    commit({ ...data, header })
  }
  function setCell(row: number, col: number, text: string) {
    const rows = data.rows.map((item, index) => (index === row ? padRow(item) : item))
    rows[row][col] = text
    commit({ ...data, rows })
  }

  return (
    <div style={{ overflow: 'auto', height: '100%' }}>
      {!readOnly && (
        <Space style={{ marginBottom: 8 }}>
          <Button size="small" icon={<PlusOutlined />} onClick={() => commit({ ...data, rows: [...data.rows, new Array(cols).fill('')] })}>
            加行
          </Button>
          <Button size="small" icon={<PlusOutlined />} onClick={() => commit({
            header: [...data.header, `列 ${cols + 1}`], rows: data.rows.map((row) => [...padRow(row), '']),
          })}>
            加列
          </Button>
        </Space>
      )}
      <table style={{ borderCollapse: 'collapse', width: '100%' }}>
        <thead>
          <tr>
            {Array.from({ length: cols }).map((_, col) => (
              <th key={col} style={{ ...CELL, background: '#fafafa' }}>
                <Input variant="borderless" value={data.header[col] ?? ''} readOnly={readOnly}
                  onChange={(event) => setHeader(col, event.target.value)} />
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {data.rows.map((row, rowIndex) => (
            <tr key={rowIndex}>
              {Array.from({ length: cols }).map((_, col) => (
                <td key={col} style={CELL}>
                  <Input variant="borderless" value={row[col] ?? ''} readOnly={readOnly}
                    onChange={(event) => setCell(rowIndex, col, event.target.value)} />
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
