import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** 一次性生成 word 示例模板（含 ${字段} 占位符）。跑完即可删。 */
public class MakeWordTemplate {
    public static void main(String[] args) throws Exception {
        try (XWPFDocument document = new XWPFDocument()) {
            XWPFParagraph title = document.createParagraph();
            title.createRun().setText("开户通知书");

            XWPFParagraph name = document.createParagraph();
            name.createRun().setText("客户姓名：${姓名}");

            XWPFParagraph no = document.createParagraph();
            no.createRun().setText("客户号：${custNo}");

            XWPFParagraph amount = document.createParagraph();
            amount.createRun().setText("开户金额：${金额}");

            XWPFParagraph date = document.createParagraph();
            date.createRun().setText("开户日期：${日期}");

            XWPFParagraph footer = document.createParagraph();
            footer.createRun().setText("本通知书由测试数据生成器产生");

            Path out = Path.of(args[0]);
            Files.createDirectories(out.toAbsolutePath().getParent());
            try (OutputStream os = Files.newOutputStream(out)) {
                document.write(os);
            }
            System.out.println("written: " + out);
        }
    }
}