package com.bb_docs.hermitix.load.store;

import java.util.List;

/** run_records 表映射；SQL 一律在 XML（同包 RunRecordMapper.xml，规范 §5）。 */
public interface RunRecordMapper {

    /**
     * 插入一行；自增 id 回填进参数载体（XML useGeneratedKeys/keyProperty）。
     * 参数不用 {@link RunRecord}：record 无 setter，Jdbc3KeyGenerator 写不进去。
     */
    int insert(RunRecordInsert row);

    /** 最近 N 条运行史（新→旧）。 */
    List<RunRecord> recent(@org.apache.ibatis.annotations.Param("limit") int limit);

    long count();
}
