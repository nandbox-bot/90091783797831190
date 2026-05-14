package com.nandbox.extension;

import com.nandbox.bots.api.Nandbox;
import com.nandbox.bots.api.NandboxClient;
import com.nandbox.bots.api.data.*;
import com.nandbox.bots.api.inmessages.*;
import com.nandbox.bots.api.outmessages.*;
import com.nandbox.bots.api.util.*;
import com.nandbox.bots.api.test.*;

import net.minidev.json.*;
import net.minidev.json.parser.JSONParser;

import com.nandbox.extension.ExtensionAdapter;
import java.io.FileInputStream;
import java.io.IOException;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;
import java.util.Properties;

public class ExtensionCustomLogic extends ExtensionAdapter {
    private Nandbox.Api api;

    private static final String CONFIG_FILE = "config.properties";
    private static final String PROP_TOKEN = "Token";
    private static final String PROP_WEATHER_API_KEY = "WeatherApiKey";
    private static final String PROP_WEATHER_API_BASE_URL = "WeatherApiBaseUrl";

    private volatile String weatherApiKey;
    private volatile String weatherApiBaseUrl;

    public static void main(String[] args) throws Exception {
        String TOKEN = "";
        Properties properties = new Properties();
        FileInputStream input = null;
        try {
            input = new FileInputStream("config.properties");
            properties.load(input);
            TOKEN = properties.getProperty("Token");
        } catch (IOException e) {
            e.printStackTrace();
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException e) {
                }
            }
        }

        NandboxClient client = NandboxClient.get();
        client.connect(TOKEN, new ExtensionCustomLogic());
    }

    @Override
    public void onConnect(Nandbox.Api api) {
        this.api = api;
        reloadIntegrationConfig();
    }

    @Override
    public void onReceive(IncomingMessage incomingMsg) {
        if (incomingMsg == null || incomingMsg.getChat() == null || incomingMsg.getFrom() == null) {
            return;
        }

        String chatId = incomingMsg.getChat().getId();
        String text = incomingMsg.getText();
        String reference = Utils.getUniqueId();
        String userId = incomingMsg.getFrom().getId();
        String appId = incomingMsg.getAppId();
        Integer chatSettings = incomingMsg.getChatSettings();

        if (text == null) {
            return;
        }

        String trimmed = text.trim();
        if (trimmed.length() == 0) {
            return;
        }

        if (startsWithCommand(trimmed, "/start") || startsWithCommand(trimmed, "/help")) {
            String help = "Weather at your fingertips\n\n" +
                    "Commands:\n" +
                    "/weather [location] - Get current weather\n" +
                    "Examples:\n" +
                    "/weather London\n" +
                    "/weather Cairo\n" +
                    "/weather 10001";
            api.sendText(chatId, help, reference, null, userId, 0, false, chatSettings, null, null, null, appId);
            return;
        }

        if (startsWithCommand(trimmed, "/weather")) {
            String location = extractCommandArgs(trimmed, "/weather");
            if (location == null || location.trim().length() == 0) {
                api.sendText(chatId, "Usage: /weather [location]", reference, null, userId, 0, false, chatSettings, null, null, null, appId);
                return;
            }

            api.sendText(chatId, "Fetching weather for " + location.trim() + "...", reference, null, userId, 0, false, chatSettings, null, null, null, appId);

            try {
                ensureIntegrationConfigLoaded();
                JSONObject weather = fetchCurrentWeather(location.trim());
                String response = formatWeatherResponse(weather);
                api.sendText(chatId, response, Utils.getUniqueId(), null, userId, 0, false, chatSettings, null, null, null, appId);
            } catch (Exception ex) {
                String msg = "Couldn't fetch weather right now. Please try again later.";
                api.sendText(chatId, msg, Utils.getUniqueId(), null, userId, 0, false, chatSettings, null, null, null, appId);
            }
            return;
        }

        String fallback = "Type /weather [location] to get the current weather.\nExample: /weather London";
        api.sendText(chatId, fallback, reference, null, userId, 0, false, chatSettings, null, null, null, appId);
    }

    @Override
    public void onReceive(JSONObject obj) {
        if (obj == null) {
            return;
        }
        if (obj.containsKey("chat") || obj.containsKey("message") || obj.containsKey("text")) {
            return;
        }

        if (obj.containsKey("event")) {
            Object ev = obj.get("event");
            if (ev != null && "reload_config".equalsIgnoreCase(String.valueOf(ev))) {
                reloadIntegrationConfig();
            }
        }
    }

    private synchronized void reloadIntegrationConfig() {
        Properties properties = new Properties();
        FileInputStream input = null;
        try {
            input = new FileInputStream(CONFIG_FILE);
            properties.load(input);
            String k = properties.getProperty(PROP_WEATHER_API_KEY);
            String b = properties.getProperty(PROP_WEATHER_API_BASE_URL);

            if (k != null) {
                k = k.trim();
            }
            if (b != null) {
                b = b.trim();
            }

            if (k != null && k.length() > 0) {
                weatherApiKey = k;
            }
            if (b != null && b.length() > 0) {
                weatherApiBaseUrl = b;
            }
        } catch (IOException e) {
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException e) {
                }
            }
        }

        if (weatherApiBaseUrl == null || weatherApiBaseUrl.trim().length() == 0) {
            weatherApiBaseUrl = "http://api.weatherapi.com/v1/";
        }
        if (!weatherApiBaseUrl.endsWith("/")) {
            weatherApiBaseUrl = weatherApiBaseUrl + "/";
        }
        if (weatherApiKey == null || weatherApiKey.trim().length() == 0) {
            weatherApiKey = "4e57492e251f4907834122714252304";
        }
    }

    private void ensureIntegrationConfigLoaded() {
        if (weatherApiKey == null || weatherApiBaseUrl == null) {
            reloadIntegrationConfig();
        }
    }

    private JSONObject fetchCurrentWeather(String location) throws Exception {
        String base = weatherApiBaseUrl;
        if (base == null) {
            base = "http://api.weatherapi.com/v1/";
        }
        if (!base.endsWith("/")) {
            base = base + "/";
        }

        String urlStr = base + "current.json?key=" + urlEncode(weatherApiKey) + "&q=" + urlEncode(location) + "&aqi=no";
        HttpURLConnection conn = null;
        InputStream is = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(12000);
            conn.setUseCaches(false);

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                is = conn.getInputStream();
            } else {
                is = conn.getErrorStream();
            }

            String body = readAll(is);
            JSONParser parser = new JSONParser(JSONParser.MODE_PERMISSIVE);
            Object parsed = parser.parse(body);
            if (!(parsed instanceof JSONObject)) {
                throw new RuntimeException("Unexpected response");
            }
            JSONObject json = (JSONObject) parsed;
            if (code < 200 || code >= 300) {
                String err = extractApiError(json);
                throw new RuntimeException(err);
            }
            if (json.containsKey("error")) {
                String err = extractApiError(json);
                throw new RuntimeException(err);
            }
            return json;
        } finally {
            if (is != null) {
                try {
                    is.close();
                } catch (IOException e) {
                }
            }
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private String formatWeatherResponse(JSONObject root) {
        if (root == null) {
            return "No weather data available.";
        }

        JSONObject location = asObject(root.get("location"));
        JSONObject current = asObject(root.get("current"));

        String name = getString(location, "name");
        String region = getString(location, "region");
        String country = getString(location, "country");
        String localtime = getString(location, "localtime");

        Double tempC = getDouble(current, "temp_c");
        Double tempF = getDouble(current, "temp_f");
        Integer isDay = getInteger(current, "is_day");
        Double windKph = getDouble(current, "wind_kph");
        String windDir = getString(current, "wind_dir");
        Integer humidity = getInteger(current, "humidity");
        Double feelslikeC = getDouble(current, "feelslike_c");
        Double precipMm = getDouble(current, "precip_mm");
        Double visKm = getDouble(current, "vis_km");
        Double uv = getDouble(current, "uv");

        JSONObject condition = asObject(current.get("condition"));
        String conditionText = getString(condition, "text");

        StringBuilder sb = new StringBuilder();
        sb.append("Current weather");
        if (name != null && name.length() > 0) {
            sb.append(" for ").append(name);
        }
        if (region != null && region.length() > 0) {
            sb.append(", ").append(region);
        }
        if (country != null && country.length() > 0) {
            sb.append(", ").append(country);
        }
        sb.append("\n");

        if (conditionText != null && conditionText.length() > 0) {
            sb.append("Condition: ").append(conditionText).append("\n");
        }
        if (tempC != null || tempF != null) {
            sb.append("Temperature: ");
            if (tempC != null) {
                sb.append(format1(tempC)).append("°C");
            }
            if (tempF != null) {
                if (tempC != null) sb.append(" / ");
                sb.append(format1(tempF)).append("°F");
            }
            sb.append("\n");
        }
        if (feelslikeC != null) {
            sb.append("Feels like: ").append(format1(feelslikeC)).append("°C\n");
        }
        if (humidity != null) {
            sb.append("Humidity: ").append(humidity).append("%\n");
        }
        if (windKph != null || (windDir != null && windDir.length() > 0)) {
            sb.append("Wind: ");
            if (windKph != null) {
                sb.append(format1(windKph)).append(" kph");
            }
            if (windDir != null && windDir.length() > 0) {
                if (windKph != null) sb.append(" ");
                sb.append(windDir);
            }
            sb.append("\n");
        }
        if (precipMm != null) {
            sb.append("Precipitation: ").append(format1(precipMm)).append(" mm\n");
        }
        if (visKm != null) {
            sb.append("Visibility: ").append(format1(visKm)).append(" km\n");
        }
        if (uv != null) {
            sb.append("UV: ").append(format1(uv)).append("\n");
        }
        if (isDay != null) {
            sb.append("Day/Night: ").append(isDay.intValue() == 1 ? "Day" : "Night").append("\n");
        }
        if (localtime != null && localtime.length() > 0) {
            sb.append("Local time: ").append(localtime);
        }

        return sb.toString().trim();
    }

    private static boolean startsWithCommand(String text, String cmd) {
        if (text == null || cmd == null) {
            return false;
        }
        String t = text.trim();
        if (!t.toLowerCase(Locale.US).startsWith(cmd.toLowerCase(Locale.US))) {
            return false;
        }
        if (t.length() == cmd.length()) {
            return true;
        }
        char c = t.charAt(cmd.length());
        return Character.isWhitespace(c) || c == '@';
    }

    private static String extractCommandArgs(String text, String cmd) {
        String t = text.trim();
        if (t.length() <= cmd.length()) {
            return "";
        }
        String rest = t.substring(cmd.length());
        if (rest.startsWith("@")) {
            int idx = rest.indexOf(' ');
            if (idx >= 0) {
                rest = rest.substring(idx);
            } else {
                return "";
            }
        }
        return rest.trim();
    }

    private static String urlEncode(String s) throws UnsupportedEncodingException {
        if (s == null) {
            return "";
        }
        return URLEncoder.encode(s, "UTF-8");
    }

    private static String readAll(InputStream is) throws IOException {
        if (is == null) {
            return "";
        }
        BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) {
            sb.append(line);
        }
        return sb.toString();
    }

    private static JSONObject asObject(Object o) {
        if (o instanceof JSONObject) {
            return (JSONObject) o;
        }
        return new JSONObject();
    }

    private static String getString(JSONObject obj, String key) {
        if (obj == null || key == null) {
            return null;
        }
        Object v = obj.get(key);
        if (v == null) {
            return null;
        }
        return String.valueOf(v);
    }

    private static Double getDouble(JSONObject obj, String key) {
        if (obj == null || key == null) {
            return null;
        }
        Object v = obj.get(key);
        if (v == null) {
            return null;
        }
        if (v instanceof Number) {
            return new Double(((Number) v).doubleValue());
        }
        try {
            return new Double(Double.parseDouble(String.valueOf(v)));
        } catch (Exception e) {
            return null;
        }
    }

    private static Integer getInteger(JSONObject obj, String key) {
        if (obj == null || key == null) {
            return null;
        }
        Object v = obj.get(key);
        if (v == null) {
            return null;
        }
        if (v instanceof Number) {
            return new Integer(((Number) v).intValue());
        }
        try {
            return new Integer(Integer.parseInt(String.valueOf(v)));
        } catch (Exception e) {
            return null;
        }
    }

    private static String format1(Double d) {
        if (d == null) {
            return "";
        }
        double val = d.doubleValue();
        long rounded = Math.round(val * 10.0);
        double one = rounded / 10.0;
        if (Math.abs(one - Math.round(one)) < 0.000001) {
            return String.valueOf((long) Math.round(one));
        }
        String s = String.valueOf(one);
        return s;
    }

    private static String extractApiError(JSONObject json) {
        if (json == null) {
            return "API error";
        }
        Object errObj = json.get("error");
        if (errObj instanceof JSONObject) {
            JSONObject e = (JSONObject) errObj;
            String msg = getString(e, "message");
            if (msg != null && msg.length() > 0) {
                return msg;
            }
        }
        return "API error";
    }
}
