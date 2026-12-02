package rc.tac.agent;

/** 模型在对话中看到的一条工具结果。 */
public record ToolResult(String name, String content) {
}
