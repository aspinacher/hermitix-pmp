// ISO 20022 示例：回显 XML 并替换根元素标识
import com.bb_docs.hermitix.mock.server.contract.RequestContext
import com.bb_docs.hermitix.mock.server.contract.ResponseContext

void execute(RequestContext request, ResponseContext response) {
    String xml = request.getPayloadText()
    response.setPayloadText(xml.replace("<pacs.008", "<pacs.002").replace("</pacs.008", "</pacs.002"))
}
