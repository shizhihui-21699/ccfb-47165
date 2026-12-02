package rc.tac.agent;

import java.util.Map;

/** 模型可调用的工具。参数为已解析的 JSON Map，返回值为 JSON 字符串。 */
public interface Tool {

    String name();

    String description();

    /** OpenAI function-calling 风格的 JSON Schema（parameters 部分）。 */
    Map<String, Object> parametersSchema();

    String run(Map<String, Object> args) throws Exception;
}
