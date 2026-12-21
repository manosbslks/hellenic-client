package gr.hellenic.client.webui;

import gr.hellenic.client.configs.Config;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.configs.ModuleStateProvider;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

public class ModulesStatusApi extends ApiBase {

    @Override
    public String getRoute() {
        return "modules-status";
    }

    @Override
    public String get() {
        Map<String, Boolean> map = new HashMap<>();
        collect(map);
        return gson.toJson(map);
    }

    private static final Field[] FIELDS = Config.class.getDeclaredFields();

    public static void collect(Map<String, Boolean> map) {
        Config config = ConfigStore.instance.getConfig();
        for (Field field : FIELDS) {
            Class<?> fieldType = field.getType();
            if (ModuleStateProvider.class.isAssignableFrom(fieldType)) {
                ModuleStateProvider moduleConfig;
                try {
                    moduleConfig = (ModuleStateProvider) field.get(config);
                } catch (IllegalAccessException e) {
                    continue;
                }

                String key = fieldType.getSimpleName();
                if (key.endsWith("Config")) {
                    key = key.substring(0, key.length() - 6);
                    if (key.equals("Blocks")) {
                        key = "BlockESP";
                    }
                    if (key.equals("Entities")) {
                        key = "EntityESP";
                    }
                }

                map.put(key, moduleConfig.isEnabled());
            }
        }
    }
}