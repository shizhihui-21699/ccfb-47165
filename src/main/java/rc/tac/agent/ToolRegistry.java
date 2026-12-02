package rc.tac.agent;

import rc.tac.json.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 工具注册表：生成发给模型的 tools schema，并分发调用。 */
public final class ToolRegistry {

    private final Map<String, Tool> tools = new LinkedHashMap<>();

    public ToolRegistry register(Tool tool) {
        tools.put(tool.name(), tool);
        return this;
    }

    public Tool get(String name) {
        Tool t = tools.get(name);
        if (t == null) throw new IllegalArgumentException("未知工具: " + name);
        return t;
    }

    public boolean has(String name) { return tools.containsKey(name); }

    /** 发给仿真模型服务的 tools 数组。 */
    public List<Map<String, Object>> schemas() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Tool t : tools.values()) {
            Map<String, Object> fn = new LinkedHashMap<>();
            fn.put("name", t.name());
            fn.put("description", t.description());
            fn.put("parameters", t.parametersSchema());
            Map<String, Object> wrapper = new LinkedHashMap<>();
            wrapper.put("type", "function");
            wrapper.put("function", fn);
            list.add(wrapper);
        }
        return list;
    }

    /** 执行工具，任何异常都包装成 JSON 错误返回给模型（让它可以自我纠正）。 */
    public String call(String name, Map<String, Object> args) {
        try {
            return get(name).run(args == null ? Map.of() : args);
        } catch (Exception e) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("error", true);
            err.put("tool", name);
            err.put("message", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            return Json.write(err);
        }
    }
}
