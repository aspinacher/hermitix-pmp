# -*- coding: utf-8 -*-
import io
sp = "hermitix-orbit/app/plugins/ops/com/bb_docs/hermitix/orbit/ops/OpsSupport.java"
with io.open(sp, encoding="utf-8") as f:
    text = f.read()
old = "        } catch (Exception e) {\n            return new LinkedHashMap<>();\n        }\n    }\n\n    /** Map → JSON 文本（失败按空对象兜底）。 */"
new = "        } catch (Exception e) {\n            e.printStackTrace();\n            return new LinkedHashMap<>();\n        }\n    }\n\n    /** Map → JSON 文本（失败按空对象兜底）。 */"
assert old in text, "catch block not found"
text = text.replace(old, new, 1)
with io.open(sp, "w", encoding="utf-8", newline="") as f:
    f.write(text)
print("exception print added")
