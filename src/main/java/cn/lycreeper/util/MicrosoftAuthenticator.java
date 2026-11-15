package cn.lycreeper.util;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import cn.lycreeper.core.LauncherPaths;

import java.awt.Desktop;
import java.io.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;

public class MicrosoftAuthenticator {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String CLIENT_ID = "8cdd8deb-b94e-444f-a348-acba988da0bd";
    /** 老版本把账号写在进程工作目录，仅用于首次迁移。 */
    private static final String LEGACY_TOKEN_FILE = "microsoft_account.json";

    private final LoginCallback callback;
    private volatile boolean cancelled = false;

    public interface LoginCallback {
        void onLog(String message);
        void onWaitingForCode(String userCode, String verificationUri);
        void onSuccess(MicrosoftAccount account);
        void onError(String error);
    }

    public static class MicrosoftAccount {
        public String username;
        public String uuid;
        public String accessToken;
        public String refreshToken;
        public Instant expiryTime;

        public boolean isTokenExpired() {
            return Instant.now().isAfter(expiryTime);
        }
    }

    private static class DeviceCodeResponse {
        String device_code;
        String user_code;
        String verification_uri;
        int expires_in;
        int interval;
    }

    private static class TokenResponse {
        String access_token;
        String refresh_token;
        int expires_in;
    }

    private static class XboxLiveResponse {
        String Token;
        DisplayClaims DisplayClaims;
    }

    private static class DisplayClaims {
        XuiClaim[] xui;
    }

    private static class XuiClaim {
        String uhs;
    }

    private static class XstsResponse {
        String Token;
    }

    private static class MinecraftLoginResponse {
        String access_token;
        int expires_in;
    }

    private static class MinecraftProfileResponse {
        String id;
        String name;
    }

    // 用于存储的账户数据
    private static class StoredAccount {
        String username;
        String uuid;
        String refreshToken;
        long expiryTime;
    }

    public MicrosoftAuthenticator(LoginCallback callback) {
        this.callback = callback;
    }

    public void cancel() {
        cancelled = true;
    }

    /**
     * 保存账号到本地文件
     */
    public static void saveAccount(MicrosoftAccount account) {
        try {
            StoredAccount stored = new StoredAccount();
            stored.username = account.username;
            stored.uuid = account.uuid;
            stored.refreshToken = account.refreshToken;
            stored.expiryTime = account.expiryTime.getEpochSecond();

            Path path = accountFile();
            LauncherPaths.createDirectories(path.getParent());
            String json = GSON.toJson(stored);
            Files.writeString(path, json, StandardCharsets.UTF_8);
            restrictPermissions(path);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    /**
     * 从本地文件加载账号
     */
    public static MicrosoftAccount loadAccount() {
        try {
            Path path = accountFile();
            if (!Files.exists(path)) {
                return null;
            }
            String json = Files.readString(path, StandardCharsets.UTF_8);
            StoredAccount stored = GSON.fromJson(json, StoredAccount.class);
            if (stored == null || stored.refreshToken == null) {
                return null;
            }

            MicrosoftAccount account = new MicrosoftAccount();
            account.username = stored.username;
            account.uuid = stored.uuid;
            account.refreshToken = stored.refreshToken;
            account.expiryTime = Instant.ofEpochSecond(stored.expiryTime);
            account.accessToken = ""; // 需要刷新获取

            return account;
        } catch (IOException e) {
            e.printStackTrace();
            return null;
        }
    }

    /**
     * 删除保存的账号
     */
    public static void deleteAccount() {
        try {
            Files.deleteIfExists(accountFile());
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    /**
     * 账号文件位置：启动器数据目录（而不是"在哪里运行就写到哪"的进程工作目录）。
     */
    private static Path accountFile() {
        Path target = LauncherPaths.accountsFile();
        if (!Files.exists(target)) {
            migrateLegacyAccount(target);
        }
        return target;
    }

    /** 老版本遗留在工作目录的账号文件：首次访问时迁移，避免用户"莫名退出登录"。 */
    private static void migrateLegacyAccount(Path target) {
        Path legacy = Paths.get(LEGACY_TOKEN_FILE);
        if (!Files.isRegularFile(legacy)) {
            return;
        }
        try {
            LauncherPaths.createDirectories(target.getParent());
            Files.move(legacy, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // 迁移失败不影响本次登录，用户重新登录即可
        }
    }

    /** 尽量收紧账号文件权限（POSIX 系统上设为仅本人可读写）。 */
    private static void restrictPermissions(Path file) {
        try {
            if (Files.getFileStore(file).supportsFileAttributeView(PosixFileAttributeView.class)) {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            }
        } catch (IOException | RuntimeException ignored) {
            // Windows 等平台不支持时跳过
        }
    }

    /**
     * 刷新访问令牌
     */
    public MicrosoftAccount refreshToken(MicrosoftAccount account) {
        if (account == null || account.refreshToken == null) {
            return null;
        }

        try {
            callback.onLog("正在刷新访问令牌...");
            TokenResponse token = refreshTokens(account.refreshToken);
            if (token == null) {
                callback.onError("刷新令牌失败");
                return null;
            }

            account.accessToken = token.access_token;
            account.refreshToken = token.refresh_token != null ? token.refresh_token : account.refreshToken;
            account.expiryTime = Instant.now().plusSeconds(token.expires_in);

            // 更新保存的账号
            saveAccount(account);
            callback.onLog("令牌刷新成功");
            return account;
        } catch (Exception e) {
            callback.onError("刷新令牌失败: " + e.getMessage());
            return null;
        }
    }

    /**
     * 使用刷新令牌获取新令牌
     */
    private TokenResponse refreshTokens(String refreshToken) throws Exception {
        HttpClient client = HttpClient.newHttpClient();

        String body = "grant_type=refresh_token" +
                "&client_id=" + CLIENT_ID +
                "&refresh_token=" + refreshToken;

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://login.microsoftonline.com/consumers/oauth2/v2.0/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return GSON.fromJson(response.body(), TokenResponse.class);
        } else {
            callback.onLog("刷新令牌失败: " + response.statusCode());
            return null;
        }
    }

    /**
     * 尝试自动登录（使用保存的账号）
     */
    public boolean tryAutoLogin() {
        MicrosoftAccount saved = loadAccount();
        if (saved == null) {
            callback.onLog("未找到已保存的账号");
            return false;
        }

        callback.onLog("发现已保存的账号: " + saved.username);

        try {
            // 使用刷新令牌获取新的访问令牌
            callback.onLog("正在刷新访问令牌...");
            TokenResponse token = refreshTokens(saved.refreshToken);
            if (token == null) {
                callback.onError("刷新令牌失败");
                return false;
            }

            // 使用新令牌进行 Xbox 验证
            callback.onLog("正在验证 Xbox Live...");
            XboxLiveResponse xboxResponse = authenticateXboxLive(token.access_token);
            if (xboxResponse == null) {
                callback.onError("Xbox Live 验证失败");
                return false;
            }

            // XSTS 验证
            callback.onLog("正在验证 XSTS...");
            XstsResponse xstsResponse = authenticateXsts(xboxResponse.Token);
            if (xstsResponse == null) {
                callback.onError("XSTS 验证失败");
                return false;
            }

            // 获取 Minecraft 令牌
            callback.onLog("正在获取 Minecraft 令牌...");
            String uhs = xboxResponse.DisplayClaims.xui[0].uhs;
            MinecraftLoginResponse minecraftLogin = loginWithXbox(uhs, xstsResponse.Token);
            if (minecraftLogin == null) {
                callback.onError("获取 Minecraft 令牌失败");
                return false;
            }

            // 获取玩家档案
            callback.onLog("正在获取玩家档案...");
            MinecraftProfileResponse profile = getMinecraftProfile(minecraftLogin.access_token);
            if (profile == null) {
                callback.onError("未购买 Minecraft 或获取档案失败");
                return false;
            }

            // 更新账号信息
            saved.username = profile.name;
            saved.uuid = profile.id;
            saved.accessToken = minecraftLogin.access_token;
            saved.refreshToken = token.refresh_token != null ? token.refresh_token : saved.refreshToken;
            saved.expiryTime = Instant.now().plusSeconds(minecraftLogin.expires_in);

            // 保存更新后的账号
            saveAccount(saved);

            callback.onLog("自动登录成功: " + profile.name);
            callback.onSuccess(saved);
            return true;

        } catch (Exception e) {
            callback.onError("自动登录失败: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    public void startLogin() {
        cancelled = false;
        new Thread(() -> {
            try {
                doLogin();
            } catch (Exception e) {
                callback.onError("登录失败: " + e.getMessage());
                e.printStackTrace();
            }
        }).start();
    }

    private void doLogin() throws Exception {
        // 1. 获取设备代码
        callback.onLog("正在获取设备代码...");
        DeviceCodeResponse deviceCode = getDeviceCode();
        if (deviceCode == null) {
            callback.onError("获取设备代码失败");
            return;
        }

        callback.onLog("设备代码: " + deviceCode.user_code);
        callback.onWaitingForCode(deviceCode.user_code, deviceCode.verification_uri);

        // 自动打开浏览器
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(new URI(deviceCode.verification_uri));
                callback.onLog("已自动打开浏览器，请输入验证码: " + deviceCode.user_code);
            }
        } catch (Exception e) {
            callback.onLog("无法自动打开浏览器，请手动访问: " + deviceCode.verification_uri);
        }

        // 2. 轮询获取令牌
        callback.onLog("等待用户授权...");
        TokenResponse token = pollForToken(deviceCode);
        if (token == null) {
            if (cancelled) {
                callback.onError("登录已取消");
            } else {
                callback.onError("授权超时或失败");
            }
            return;
        }

        callback.onLog("获取微软令牌成功");

        // 3. XBox Live 验证
        callback.onLog("正在验证 Xbox Live...");
        XboxLiveResponse xboxResponse = authenticateXboxLive(token.access_token);
        if (xboxResponse == null) {
            callback.onError("Xbox Live 验证失败");
            return;
        }

        // 4. XSTS 验证
        callback.onLog("正在验证 XSTS...");
        XstsResponse xstsResponse = authenticateXsts(xboxResponse.Token);
        if (xstsResponse == null) {
            callback.onError("XSTS 验证失败");
            return;
        }

        // 5. 获取 Minecraft 令牌
        callback.onLog("正在获取 Minecraft 令牌...");
        String uhs = xboxResponse.DisplayClaims.xui[0].uhs;
        MinecraftLoginResponse minecraftLogin = loginWithXbox(uhs, xstsResponse.Token);
        if (minecraftLogin == null) {
            callback.onError("获取 Minecraft 令牌失败");
            return;
        }

        // 6. 获取玩家档案
        callback.onLog("正在获取玩家档案...");
        MinecraftProfileResponse profile = getMinecraftProfile(minecraftLogin.access_token);
        if (profile == null) {
            callback.onError("未购买 Minecraft 或获取档案失败");
            return;
        }

        // 7. 构建账户信息
        MicrosoftAccount account = new MicrosoftAccount();
        account.username = profile.name;
        account.uuid = profile.id;
        account.accessToken = minecraftLogin.access_token;
        account.refreshToken = token.refresh_token;
        account.expiryTime = Instant.now().plusSeconds(minecraftLogin.expires_in);

        // 保存账号
        saveAccount(account);

        callback.onLog("登录成功: " + profile.name);
        callback.onSuccess(account);
    }

    private DeviceCodeResponse getDeviceCode() throws Exception {
        HttpClient client = HttpClient.newHttpClient();

        String body = "client_id=" + CLIENT_ID +
                "&scope=XboxLive.signin%20offline_access";

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return GSON.fromJson(response.body(), DeviceCodeResponse.class);
        } else {
            callback.onLog("获取设备代码失败: " + response.statusCode());
            return null;
        }
    }

    private TokenResponse pollForToken(DeviceCodeResponse deviceCode) throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        int attempts = 0;
        int maxAttempts = deviceCode.expires_in / deviceCode.interval;

        while (attempts < maxAttempts && !cancelled) {
            Thread.sleep(deviceCode.interval * 1000L);

            String body = "grant_type=urn:ietf:params:oauth:grant-type:device_code" +
                    "&client_id=" + CLIENT_ID +
                    "&device_code=" + deviceCode.device_code;

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://login.microsoftonline.com/consumers/oauth2/v2.0/token"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 200) {
                return GSON.fromJson(response.body(), TokenResponse.class);
            } else {
                String error = "";
                try {
                    JsonObject errorObj = JsonParser.parseString(response.body()).getAsJsonObject();
                    if (errorObj.has("error")) {
                        error = errorObj.get("error").getAsString();
                    }
                } catch (Exception e) {
                    error = "unknown";
                }

                if ("authorization_pending".equals(error)) {
                    attempts++;
                    callback.onLog("等待授权中... (" + attempts + "/" + maxAttempts + ")");
                } else if ("slow_down".equals(error)) {
                    Thread.sleep(5000);
                    attempts++;
                } else {
                    callback.onLog("获取令牌失败: " + error);
                    return null;
                }
            }
        }
        return null;
    }

    private XboxLiveResponse authenticateXboxLive(String microsoftToken) throws Exception {
        HttpClient client = HttpClient.newHttpClient();

        JsonObject properties = new JsonObject();
        properties.addProperty("AuthMethod", "RPS");
        properties.addProperty("SiteName", "user.auth.xboxlive.com");
        properties.addProperty("RpsTicket", "d=" + microsoftToken);

        JsonObject payload = new JsonObject();
        payload.add("Properties", properties);
        payload.addProperty("RelyingParty", "http://auth.xboxlive.com");
        payload.addProperty("TokenType", "JWT");

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://user.auth.xboxlive.com/user/authenticate"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();

            XboxLiveResponse result = new XboxLiveResponse();
            result.Token = json.get("Token").getAsString();

            if (json.has("DisplayClaims")) {
                JsonObject displayClaims = json.getAsJsonObject("DisplayClaims");
                if (displayClaims != null && displayClaims.has("xui")) {
                    JsonArray xuiArray = displayClaims.getAsJsonArray("xui");
                    if (xuiArray != null && xuiArray.size() > 0) {
                        JsonObject xui = xuiArray.get(0).getAsJsonObject();
                        DisplayClaims claims = new DisplayClaims();
                        XuiClaim claim = new XuiClaim();
                        claim.uhs = xui.get("uhs").getAsString();
                        claims.xui = new XuiClaim[]{claim};
                        result.DisplayClaims = claims;
                    }
                }
            }
            return result;
        } else {
            callback.onLog("Xbox Live 验证失败: " + response.statusCode());
            return null;
        }
    }

    private XstsResponse authenticateXsts(String xboxToken) throws Exception {
        HttpClient client = HttpClient.newHttpClient();

        JsonArray userTokens = new JsonArray();
        userTokens.add(xboxToken);

        JsonObject properties = new JsonObject();
        properties.addProperty("SandboxId", "RETAIL");
        properties.add("UserTokens", userTokens);

        JsonObject payload = new JsonObject();
        payload.add("Properties", properties);
        payload.addProperty("RelyingParty", "rp://api.minecraftservices.com/");
        payload.addProperty("TokenType", "JWT");

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://xsts.auth.xboxlive.com/xsts/authorize"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            XstsResponse result = new XstsResponse();
            result.Token = json.get("Token").getAsString();
            return result;
        } else {
            callback.onLog("XSTS 验证失败: " + response.statusCode());
            return null;
        }
    }

    private MinecraftLoginResponse loginWithXbox(String uhs, String xstsToken) throws Exception {
        HttpClient client = HttpClient.newHttpClient();

        JsonObject payload = new JsonObject();
        payload.addProperty("identityToken", "XBL3.0 x=" + uhs + ";" + xstsToken);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://api.minecraftservices.com/authentication/login_with_xbox"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return GSON.fromJson(response.body(), MinecraftLoginResponse.class);
        } else {
            callback.onLog("Minecraft 登录失败: " + response.statusCode());
            return null;
        }
    }

    private MinecraftProfileResponse getMinecraftProfile(String accessToken) throws Exception {
        HttpClient client = HttpClient.newHttpClient();

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://api.minecraftservices.com/minecraft/profile"))
                .header("Authorization", "Bearer " + accessToken)
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return GSON.fromJson(response.body(), MinecraftProfileResponse.class);
        } else {
            callback.onLog("获取玩家档案失败: " + response.statusCode());
            return null;
        }
    }

    /**
     * 检查是否有保存的账号
     */
    public static boolean hasSavedAccount() {
        return Files.exists(accountFile());
    }

    /**
     * 获取保存的账号信息（不验证有效性）
     */
    public static MicrosoftAccount getSavedAccountInfo() {
        return loadAccount();
    }
}