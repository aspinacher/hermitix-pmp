package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.Value;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 影像合成输出端（docs/31 #24、docs/32 MDU-14）：底图 + 字段文字 + 图章位 + 噪声，
 * 每行一张图——给影像平台造「凭证/证件影像」测试数据。
 *
 * <p>参数：{@code background}（底图路径，工作区相对；缺省白底）、
 * {@code fields}（要叠加文字的字段，默认全部；按 {@code 字段名: 值} 竖排）、
 * {@code seal}（图章位虚线圈，默认是）、{@code sealText}（章内文字，默认「印」）、
 * {@code noise}（噪声强度 0~1，默认 0.05——模拟扫描噪点）、
 * {@code width}/{@code height}（缺省取底图尺寸或 800×500）、{@code format}（png/jpg）。
 *
 * <p>**噪声是确定性的**（按行号+种子派生的 {@link Random}，不是全局随机流）：
 * 否则同种子两次产出的 png 逐字节不同，replay 永远不一致（docs/28 §37 同款
 * 「落盘那一步引入不确定性」的防范，见 docs/32 §2 复现性红线）。
 */
public final class ImageCanvasSink implements Sink {

    static {
        System.setProperty("java.awt.headless", "true");
    }

    private Path target;
    private BufferedImage background;
    private List<String> fields = List.of();
    private boolean seal = true;
    private String sealText = "印";
    private double noise = 0.05;
    private int width = 800;
    private int height = 500;
    private String format = "png";
    private long seed;

    @Override
    public String type() {
        return "image-canvas";
    }

    @Override
    public void open(SinkContext ctx) {
        target = ctx.target();
        Map<String, Object> options = ctx.options();
        if (options.get("fields") instanceof List<?> list) {
            fields = list.stream().map(String::valueOf).toList();
        }
        seal = options.get("seal") == null
                || Boolean.parseBoolean(String.valueOf(options.get("seal")));
        sealText = options.get("sealText") == null ? "印" : String.valueOf(options.get("sealText"));
        if (options.get("noise") != null) {
            noise = Double.parseDouble(String.valueOf(options.get("noise")).trim());
        }
        format = String.valueOf(options.getOrDefault("format", "png")).toLowerCase();
        width = positive(options.get("width"), 800);
        height = positive(options.get("height"), 500);

        Object bgRel = options.get("background");
        if (bgRel != null && !String.valueOf(bgRel).isBlank()) {
            Path bg = ctx.base() == null
                    ? Path.of(String.valueOf(bgRel))
                    : ctx.base().resolve(String.valueOf(bgRel)).normalize();
            if (!Files.isRegularFile(bg)) {
                throw new IllegalArgumentException("底图不存在：" + bg);
            }
            try {
                background = ImageIO.read(bg.toFile());
                width = background.getWidth();
                height = background.getHeight();
            } catch (IOException e) {
                throw new IllegalArgumentException("底图无法解析：" + bg + "：" + e.getMessage());
            }
        }
        seed = ctx.target().getFileName().toString().hashCode();
    }

    @Override
    public void write(RowData row) {
        List<RowData.NamedValue> selected = fields.isEmpty() ? row.values()
                : row.values().stream().filter(nv -> fields.contains(nv.name())).toList();
        for (String field : fields) {
            if (row.value(field) == null) {
                throw new IllegalArgumentException(
                        "image-canvas 的 fields 引用了不存在的字段：" + field);
            }
        }

        BufferedImage image = background == null
                ? new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
                : deepCopy(background);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            if (background == null) {
                g.setColor(Color.WHITE);
                g.fillRect(0, 0, width, height);
            }
            int y = 40;
            for (RowData.NamedValue nv : selected) {
                String line = nv.name() + ": " + (nv.value() == null || nv.value().asText() == null
                        ? "" : nv.value().asText());
                g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, Math.max(12, height / 30)));
                g.setColor(Color.DARK_GRAY);
                g.drawString(line, 24, y);
                y += Math.max(24, height / Math.max(8, selected.size() + 4));
            }
            if (seal) {
                drawSeal(g);
            }
            if (noise > 0) {
                addNoise(image, row.rowIndex());
            }
        } finally {
            g.dispose();
        }
        try {
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            if (!ImageIO.write(image, format, target.toFile())) {
                throw new IllegalArgumentException("不支持的图片格式：" + format);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("写影像失败：" + target, e);
        }
    }

    /** 右下角图章位：双圈虚线圈 + 半透明章字（给盖章/验章环节留位）。 */
    private void drawSeal(Graphics2D g) {
        int cx = width - 110;
        int cy = height - 110;
        int r = 60;
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.7f));
        g.setColor(new Color(180, 30, 30));
        for (int i = 0; i < 360; i += 5) {
            double a1 = Math.toRadians(i);
            double a2 = Math.toRadians(i + 5);
            g.drawLine((int) (cx + r * Math.cos(a1)), (int) (cy + r * Math.sin(a1)),
                    (int) (cx + r * Math.cos(a2)), (int) (cy + r * Math.sin(a2)));
        }
        int r2 = r - 6;
        for (int i = 0; i < 360; i += 5) {
            double a1 = Math.toRadians(i);
            double a2 = Math.toRadians(i + 5);
            g.drawLine((int) (cx + r2 * Math.cos(a1)), (int) (cy + r2 * Math.sin(a1)),
                    (int) (cx + r2 * Math.cos(a2)), (int) (cy + r2 * Math.sin(a2)));
        }
        g.setFont(new Font(Font.SERIF, Font.BOLD, 34));
        FontMetrics fm = g.getFontMetrics();
        int tw = fm.stringWidth(sealText);
        g.drawString(sealText, cx - tw / 2, cy + fm.getAscent() / 2 - 4);
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 1f));
    }

    /**
     * 噪声：按「文件名 + 行号」派生的确定性 Random——同种子重跑逐字节一致。
     * 只扰动亮度通道（RGB 三通道同量偏移），不改变整体构图。
     */
    private void addNoise(BufferedImage image, long rowIndex) {
        Random random = new Random(seed * 1009 + rowIndex);
        int pixels = (int) (width * height * noise);
        for (int i = 0; i < pixels; i++) {
            int x = random.nextInt(width);
            int y = random.nextInt(height);
            int rgb = image.getRGB(x, y);
            int delta = random.nextInt(24) - 12;
            int r = clamp(((rgb >> 16) & 0xFF) + delta);
            int g = clamp(((rgb >> 8) & 0xFF) + delta);
            int b = clamp((rgb & 0xFF) + delta);
            image.setRGB(x, y, (r << 16) | (g << 8) | b);
        }
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    private static BufferedImage deepCopy(BufferedImage src) {
        BufferedImage copy = new BufferedImage(src.getWidth(), src.getHeight(),
                src.getType() == 0 ? BufferedImage.TYPE_INT_RGB : src.getType());
        Graphics2D g = copy.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return copy;
    }

    private static int positive(Object v, int def) {
        if (v == null) {
            return def;
        }
        int n = v instanceof Number m ? m.intValue() : Integer.parseInt(String.valueOf(v).trim());
        if (n <= 0) {
            throw new IllegalArgumentException("image-canvas 尺寸必须是正整数：" + n);
        }
        return n;
    }

    @Override
    public void close() {
        // 每行即时落盘（write 内已写文件），无累积状态需要清理
    }

    @Override
    public List<Path> artifacts() {
        return target == null ? List.of() : List.of(target);
    }
}
