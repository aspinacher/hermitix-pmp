package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.time.LocalDate;
import java.util.List;

/**
 * 日期生成器：在 {@code [from, to]} 之间均匀取一天。
 *
 * <p>产出**逻辑类型为 DATE** 的值（见 {@code Value.ofDate}），让 JDBC / Excel
 * 输出端建真正的日期列；呈现文本仍按 {@code format}（默认 {@code yyyyMMdd}），
 * 所以定长 / CSV 等文本输出端的产物**不变**。
 */
public final class DateGenerator implements Generator {

    @Override
    public String type() {
        return "date";
    }

    @Override
    public Value generate(GenContext ctx) {
        LocalDate from = LocalDate.parse(Options.str(ctx, "from", "2026-01-01"));
        LocalDate to = LocalDate.parse(Options.str(ctx, "to", "2026-12-31"));
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("date 生成器 from > to：" + ctx.options());
        }
        long span = to.toEpochDay() - from.toEpochDay() + 1;
        long offset = ctx.rng().nextLong(0, span);
        LocalDate date = LocalDate.ofEpochDay(from.toEpochDay() + offset);
        String format = Options.str(ctx, "format", "yyyyMMdd");
        // 逻辑类型是 DATE（让 JDBC/Excel 建真正的日期列），呈现文本仍按 format。
        // 此前这里返回 Value.of(格式化字符串)，类型退化为 STRING：
        // 反推数据库日期列时自建表会建成 VARCHAR，小数也被 NUMERIC(100000,0) 抹平。
        return Value.ofDate(date, format);
    }

    /** 区间与格式都要配（{@code GeneratorCatalog} 早写着「可配格式」）。 */
    @Override
    public List<ParamSpec> params() {
        return List.of(
                ParamSpec.text("from", "起始日期（yyyy-MM-dd）", "2026-01-01"),
                ParamSpec.text("to", "截止日期（yyyy-MM-dd）", "2026-12-31"),
                ParamSpec.text("format", "呈现格式", "yyyyMMdd"));
    }
}
