package com.water.widget;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Random;

/**
 * 服务端 API 封装。
 *
 * 统一请求头：
 *   Content-Type: application/json
 *   ApplicationType: 1,5 或 1,1
 *   Authorization: <token>
 */
public class IlifeApi {
    static final String GATEWAY = BuildConfig.API_GATEWAY;
    static final String CID = BuildConfig.API_CID;
    private static final String SIGN_SALT = BuildConfig.SIGN_SALT;
    private static volatile long appServerTimeOffsetMillis;
    private static final String UA = "WaterWidget/" + BuildConfig.VERSION_NAME + " (Android)";
    private static final String DEVICE_LOGIN_REJECTED_MESSAGE =
            "设备登录信息未被接受，请检查是否填反或重新完成设备登录";

    public interface ImgCallback {
        void onResult(byte[] bytes, String err);
    }

    public interface JsonCallback {
        void onResult(JSONObject json, String err);
    }

    public interface TextCallback {
        void onResult(String text, String err);
    }

    // ====== 签名 ======

    /**
     * 积分任务签名。
     * 实际算法通过 BuildConfig 注入的参数完成，源码中不含具体实现。
     * 本地构建时需在项目根目录创建 secrets.properties 并填入：
     *   API_GATEWAY=https://example.com/api/v1
     *   SIGN_SALT=your_salt_here
     *   API_CID=your_cid_here
     */
    public static String sign(String adId, String token, String uid) {
        if (SIGN_SALT == null || SIGN_SALT.isEmpty()) {
            return "";
        }
        return Signer.sign(adId, token, uid, SIGN_SALT);
    }

    // ====== 登录流程 ======

    public static String newCaptchaKey() {
        String chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        StringBuilder sb = new StringBuilder();
        Random r = new Random();
        for (int i = 0; i < 10; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }

    public static void captcha(final String s, final ImgCallback cb) {
        new Thread(() -> {
            HttpURLConnection c = null;
            final byte[] result;
            try {
                String u = GATEWAY + "/captcha/?s=" + URLEncoder.encode(s, "UTF-8")
                        + "&r=" + System.currentTimeMillis();
                c = (HttpURLConnection) new URL(u).openConnection();
                c.setRequestMethod("GET");
                c.setRequestProperty("User-Agent", UA);
                c.setConnectTimeout(15000);
                c.setReadTimeout(15000);
                InputStream is = c.getInputStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
                result = out.toByteArray();
            } catch (java.io.IOException e) {
                cb.onResult(null, e.getMessage());
                return;
            } finally {
                if (c != null) c.disconnect();
            }
            cb.onResult(result, null);
        }).start();
    }

    public static void sendSms(final String phone, final String graphCode, final String s,
                               final boolean asApp, final JsonCallback cb) {
        JSONObject body = new JSONObject();
        try {
            body.put("un", phone);
            body.put("authCode", graphCode);
            body.put("s", s);
        } catch (JSONException e) {
            throw new IllegalStateException("无法创建短信请求", e);
        }
        if (asApp) requestApp("POST", "/acc/login/code", body, null, OfficialProtocol.APP, cb);
        else post("/acc/login/code", body, null, cb);
    }

    public static void login(final String phone, final String smsCode, final JsonCallback cb) {
        login(phone, smsCode, false, cb);
    }

    /**
     * 登录。
     * @param asApp true=用设备控制方式登录（ApplicationType=1,1）
     *              false=用账户服务方式登录（ApplicationType=1,5）
     */
    public static void login(final String phone, final String smsCode,
                             final boolean asApp, final JsonCallback cb) {
        new Thread(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("authCode", smsCode);
                body.put("un", phone);
                String url = GATEWAY + "/acc/login";
                if (asApp) {
                    long serverTime = System.currentTimeMillis() + appServerTimeOffsetMillis;
                    url += "?sign=" + ProtocolSign.login(phone, smsCode, serverTime);
                } else {
                    body.put("openCode", "");
                    body.put("cid", CID);
                }
                String resp = httpRawApp("POST", url, body.toString(), null,
                        asApp ? "1,1" : "1,5", asApp ? OfficialProtocol.APP : OfficialProtocol.MINI_LOGIN);
                cb.onResult(new JSONObject(resp), null);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
            }
        }).start();
    }

    // ====== 账户信息 ======

    /** 取账户信息，含 uid（id 字段）。用于补全 Account.uid。 */
    public static void viewInfo(Context ctx, final JsonCallback cb) {
        get(ctx, "/acc/view-info", cb);
    }

    // ====== 积分任务 ======

    public static void missionLst(Context ctx, final JsonCallback cb) {
        get(ctx, "/acc/score/mission-lst", cb);
    }

    /** 用指定 token 获取任务列表（用于双平台合并）。 */
    public static void missionLstWithToken(final String token, final JsonCallback cb) {
        missionLstWithToken(token, false, cb);
    }

    public static void missionLstWithToken(final String token, final boolean useApp, final JsonCallback cb) {
        new Thread(() -> {
            try {
                String body = httpRawApp("GET", GATEWAY + "/acc/score/mission-lst", null, token,
                        useApp ? "1,1" : "1,5", useApp ? OfficialProtocol.APP : OfficialProtocol.MINI_TASK);
                cb.onResult(new JSONObject(body), null);
            } catch (Exception e) {
                cb.onResult(null, e.getMessage());
            }
        }).start();
    }

    /** 执行任务前，使用独立积分接口更新完成次数及累计积分。 */
    public static void taskDataWithToken(final String token, final boolean useApp, final JsonCallback cb) {
        missionLstWithToken(token, useApp, (missions, err) -> {
            if (missions == null || missions.optInt("code", -999) != 0) {
                cb.onResult(missions, err);
                return;
            }
            accountScoreWithToken(token, useApp, (score, scoreErr) -> {
                if (score == null || score.optInt("code", -999) != 0) {
                    cb.onResult(score, scoreErr);
                    return;
                }
                try {
                    missions.getJSONObject("data").put("accScoreRsp", score.getJSONObject("data"));
                } catch (JSONException e) {
                    cb.onResult(null, e.getMessage());
                    return;
                }
                cb.onResult(missions, null);
            });
        });
    }

    /** 获取积分明细（用于校验任务是否已完成）。 */
    public static void scoreLst(final Context ctx, final JsonCallback cb) {
        get(ctx, "/acc/score/score-lst?page=0&size=200&hasCount=1", cb);
    }

    /** 用指定 token 获取账户信息（uid/eid/手机号）。 */
    public static void viewInfoWithToken(final String token, final JsonCallback cb) {
        new Thread(() -> {
            final JSONObject result;
            try {
                String body = httpRawApp("GET", GATEWAY + "/acc/view-info", null, token,
                        "1,1", OfficialProtocol.APP);
                result = new JSONObject(body);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
                return;
            }
            cb.onResult(result, null);
        }).start();
    }

    /** 只读检查 App 会话；不轮换或覆盖本地登录信息。 */
    public static void accountStatWithToken(final String appToken, final String uid, final JsonCallback cb) {
        new Thread(() -> {
            try {
                String effectiveUid = uid;
                if (effectiveUid == null || effectiveUid.isEmpty()) {
                    JSONObject info = new JSONObject(httpRawApp("GET", GATEWAY + "/acc/view-info",
                            null, appToken, "1,1", OfficialProtocol.APP));
                    if (info.optInt("code", -999) != 0) {
                        cb.onResult(info, null);
                        return;
                    }
                    JSONObject data = info.optJSONObject("data");
                    effectiveUid = data != null ? data.optString("id", "") : "";
                    if (effectiveUid.isEmpty()) {
                        cb.onResult(null, "账号信息未完整返回，请重试");
                        return;
                    }
                }
                String signature = Signer.signApp("", appToken, effectiveUid, BuildConfig.APP_SIGN_SALT,
                        System.currentTimeMillis() + appServerTimeOffsetMillis);
                String response = httpRawApp("GET", GATEWAY + "/acc/stat?sign=" + signature,
                        null, appToken, "1,1", OfficialProtocol.APP);
                cb.onResult(new JSONObject(response), null);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
            }
        }).start();
    }

    /**
     * 只读探测一条手动导入的登录信息。
     * 同时检查两种请求头下的账户信息、任务目录和设备首页，供本地判断登录平台。
     */
    public static void probeToken(final String token, final JsonCallback cb) {
        new Thread(() -> {
            JSONObject result = new JSONObject();
            String firstError = null;
            String[][] requests = new String[][] {
                    {"viewMain", "/acc/view-info", "1,5"},
                    {"viewApp", "/acc/view-info", "1,1"},
                    {"missionMain", "/acc/score/mission-lst", "1,5"},
                    {"masterApp", "/ui/app/master", "1,1"}
            };
            for (String[] request : requests) {
                try {
                    String body = httpRawApp("GET", GATEWAY + request[1], null, token, request[2]);
                    result.put(request[0], new JSONObject(body));
                } catch (java.io.IOException | JSONException e) {
                    if (firstError == null) firstError = e.getMessage();
                }
            }
            cb.onResult(result, firstError);
        }).start();
    }

    /** 用指定 token 获取积分明细。未说明通道时保持小程序请求头。 */
    public static void scoreLstWithToken(final String token, final JsonCallback cb) {
        scoreLstWithToken(token, false, cb);
    }

    /** useApp 为 true 时跟随 App 通道，避免把 App token 固定发成 1,5。 */
    public static void scoreLstWithToken(final String token, final boolean useApp, final JsonCallback cb) {
        new Thread(() -> {
            final JSONObject result;
            try {
                String body = httpRawApp("GET", GATEWAY + "/acc/score/score-lst?page=0&size=200&hasCount=1",
                        null, token, useApp ? "1,1" : "1,5",
                        useApp ? OfficialProtocol.APP : OfficialProtocol.MINI_TASK);
                result = new JSONObject(body);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
                return;
            }
            cb.onResult(result, null);
        }).start();
    }

    /** 用设备控制登录信息获取最近账单；type=91 为设备消费。 */
    public static void billListWithToken(final String token, final JsonCallback cb) {
        billListWithToken(token, 0, cb);
    }

    public static void billListWithToken(final String token, final int page, final JsonCallback cb) {
        requestApp("GET", "/bill/lst-owner?page=" + page + "&size=20", null, token, cb);
    }

    /** 使用设备控制登录信息获取账户钱包。 */
    public static void walletOwnerWithToken(final String appToken, final JsonCallback cb) {
        requestApp("GET", "/acc/wallet/owner", null, appToken, cb);
    }

    /** 使用设备登录信息读取可用积分。 */
    public static void accountScoreWithToken(final String appToken, final JsonCallback cb) {
        requestApp("GET", "/acc/score/acc-score", null, appToken, cb);
    }

    public static void accountScoreWithToken(final String token, final boolean useApp, final JsonCallback cb) {
        new Thread(() -> {
            try {
                String body = httpRawApp("GET", GATEWAY + "/acc/score/acc-score", null, token,
                        useApp ? "1,1" : "1,5", useApp ? OfficialProtocol.APP : OfficialProtocol.MINI_TASK);
                cb.onResult(new JSONObject(body), null);
            } catch (java.io.IOException | org.json.JSONException e) {
                cb.onResult(null, e.getMessage());
            }
        }).start();
    }

    /** 兑换仅提交一次；网络结果不明确时由调用方核验，不自动重试。 */
    public static void exchangeScoreWithToken(final String appToken, final String endpointId,
                                              final int score, final JsonCallback cb) {
        requestApp("POST", "/acc/score/score-use",
                ScoreExchangeParser.INSTANCE.requestBody(endpointId, score), appToken, cb);
    }

    public static void exchangeBillWithToken(final String appToken, final String billId,
                                             final JsonCallback cb) {
        requestApp("GET", "/bill/view-full?id=" + enc(billId), null, appToken, cb);
    }

    /** 获取指定钱包端点的充值产品。 */
    public static void rechargeProductsWithToken(final String appToken,
                                                 final String endpointId,
                                                 final JsonCallback cb) {
        String path = "/prd/lst?eid=" + enc(endpointId)
                + "&type=1&status=1&all=false&did=&page=0&size=100&hasCount=false";
        requestApp("GET", path, null, appToken, cb);
    }

    /** 为指定钱包和充值产品创建订单。 */
    public static void createRechargeOrderWithToken(final String appToken,
                                                    final String endpointId,
                                                    final String ownerId,
                                                    final String productId,
                                                    final JsonCallback cb) {
        requestApp(
                "POST",
                "/bill/save",
                rechargeOrderBody(endpointId, ownerId, productId),
                appToken,
                cb
        );
    }

    /** 获取支付宝 SDK 所需的支付字符串。 */
    public static void prepayAlipayWithToken(final String appToken,
                                             final String orderId,
                                             final JsonCallback cb) {
        requestApp("GET", "/trans/prepay/21?id=" + enc(orderId), null, appToken, cb);
    }

    static JSONObject rechargeOrderBody(String endpointId, String ownerId, String productId) {
        try {
            return new JSONObject()
                    .put("cata", 1)
                    .put("contact", new JSONObject().put("id", ownerId))
                    .put("ep", new JSONObject().put("id", endpointId))
                    .put("note", "钱包充值")
                    .put("owner", new JSONObject().put("id", ownerId))
                    .put("prds", new org.json.JSONArray().put(
                            new JSONObject().put("id", productId).put("count", 1)
                    ));
        } catch (JSONException e) {
            throw new IllegalStateException("无法创建充值订单请求", e);
        }
    }

    /** 用指定 token 执行积分任务（用于双平台合并）。 */
    public static void scoreSendWithToken(final String token, final String uid,
                                          final String adId, final int score, final boolean useApp, final JsonCallback cb) {
        new Thread(() -> {
            try {
                String effectiveUid = uid;
                if (effectiveUid == null || effectiveUid.isEmpty()) {
                    effectiveUid = fetchUidSync(token);
                }
                JSONObject body = new JSONObject();
                body.put("adId", adId);
                body.put("type", 101);
                if (useApp) {
                    body.put("addScore", score);
                    body.put("addScoreType", "1705776998".equals(adId) ? 2 : 4);
                }
                String resp = postScore(token, effectiveUid, adId, body, useApp);
                cb.onResult(new JSONObject(resp), null);
            } catch (Exception e) {
                cb.onResult(null, e.getMessage());
            }
        }).start();
    }

    /** 每日签到。weekDay: 1=周一...7=周日, signAdId: 签到adId(通常为"DAILY_CHECK_IN")。 */
    public static void scoreSendSignIn(final String token, final String uid,
                                       final int weekDay, final String signAdId, final int score,
                                       final boolean useApp, final JsonCallback cb) {
        new Thread(() -> {
            try {
                String effectiveUid = uid;
                if (effectiveUid == null || effectiveUid.isEmpty()) {
                    effectiveUid = fetchUidSync(token);
                }
                JSONObject body = new JSONObject();
                body.put(useApp ? "weekday" : "weekDay", weekDay);
                if (useApp) {
                    body.put("addScore", score);
                    body.put("addScoreType", 1);
                }
                body.put("adId", signAdId);
                String resp = postScore(token, effectiveUid, signAdId, body, useApp);
                cb.onResult(new JSONObject(resp), null);
            } catch (Exception e) {
                cb.onResult(null, e.getMessage());
            }
        }).start();
    }

    /**
     * 完成任务（带签名）。
     * POST /acc/score/score-send?sign=<sign>&s=true  body={adId, type:101}
     */
    public static void scoreSend(final Context ctx, final String adId, final JsonCallback cb) {
        new Thread(() -> {
            Account acc = AccountStore.getCurrent(ctx);
            if (acc == null || !acc.hasToken()) {
                cb.onResult(null, "未登录");
                return;
            }
            // 确保 uid 存在
            String uid = acc.uid;
            if (uid == null || uid.isEmpty()) {
                // 同步取 uid
                uid = fetchUidSync(acc.token);
                if (uid != null && !uid.isEmpty()) {
                    final String resolvedUid = uid;
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(
                            () -> AccountStore.updateUid(ctx, acc.phone, acc.token, resolvedUid));
                }
            }
            JSONObject body = new JSONObject();
            try {
                body.put("adId", adId);
                body.put("type", 101);
            } catch (Exception ignored) {}
            try {
                String resp = postScore(acc.token, uid, adId, body, false);
                cb.onResult(new JSONObject(resp), null);
            } catch (Exception e) {
                cb.onResult(null, e.getMessage());
            }
        }).start();
    }

    private static String postScore(String token, String uid, String adId,
                                    JSONObject body, boolean useApp) throws Exception {
        if (useApp) {
            String signature = ProtocolSign.score(adId, token, uid,
                    System.currentTimeMillis() + appServerTimeOffsetMillis);
            String url = GATEWAY + "/acc/score/score-send?sign=" + signature + "&s=1";
            return httpRawApp("POST", url, body.toString(), token, "1,1", OfficialProtocol.APP);
        }
        String signature = Signer.signMini(adId, token, uid, BuildConfig.MINI_SIGN_SALT,
                System.currentTimeMillis());
        return httpRawApp("POST", GATEWAY + "/acc/score/score-send?sign=" + signature,
                body.toString(), token, "1,5", "2.0.178");
    }

    /** 同步获取 uid（从 view-info）。 */
    private static String fetchUidSync(String token) {
        try {
            String resp = httpRaw("GET", GATEWAY + "/acc/view-info", null, token);
            JSONObject json = new JSONObject(resp);
            if (json.optInt("code", -999) == 0) {
                JSONObject data = json.optJSONObject("data");
                if (data != null) return data.optString("id", "");
            }
        } catch (Exception ignored) {}
        return "";
    }

    // ====== 设备 ======

    public static void masterWithToken(final String token, final boolean useApp, final JsonCallback cb) {
        new Thread(() -> {
            String appType = useApp ? "1,1" : "1,5";
            final JSONObject result;
            try {
                String body = httpRawApp("GET", GATEWAY + "/ui/app/master", null, token, appType);
                result = new JSONObject(body);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
                return;
            }
            cb.onResult(result, null);
        }).start();
    }

    /**
     * 设置服务端账号的「使用积分」偏好。
     *
     * 原版链路：BaseDeviceDetailActivity.Y0(int) → POST /acc/upt body {useScore:0|1}。
     * 这是账号偏好位，不是积分余额，也不改 dev/start 的 ptype；服务端在结算时据此抵扣积分。
     * 只提交被修改的字段，不携带其他账号信息；App 通道（1,1）无签名要求。
     *
     * @param enabled true 写 1（使用积分），false 写 0
     */
    public static void setUseScore(final String appToken, final boolean enabled, final JsonCallback cb) {
        new Thread(() -> {
            if (appToken == null || appToken.isEmpty()) {
                cb.onResult(null, "需要用水登录信息，请先完成用水登录");
                return;
            }
            final JSONObject result;
            try {
                JSONObject body = new JSONObject();
                body.put("useScore", enabled ? 1 : 0);
                String response = httpRawApp("POST", GATEWAY + "/acc/upt", body.toString(),
                        appToken, "1,1", OfficialProtocol.APP);
                result = new JSONObject(response);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
                return;
            }
            cb.onResult(result, null);
        }).start();
    }

    /**
     * 读取服务端账号主数据（原始 master 响应），由调用方解析 data.account.useScore。
     * 不在本方法内裁剪字段，便于 UseScoreSync 对响应信封做统一判定。
     */
    public static void readUseScore(final String appToken, final JsonCallback cb) {
        masterWithToken(appToken, true, cb);
    }

    public static void devStart(Context ctx, final String did, final TextCallback cb) {
        new Thread(() -> {
            Account acc = AccountStore.getCurrent(ctx);
            if (acc == null || (!acc.hasToken() && !acc.hasAppToken())) {
                cb.onResult(null, "未登录");
                return;
            }
            if (!acc.hasAppToken()) {
                cb.onResult(null, "需要设备控制登录信息，请先在账户中添加");
                return;
            }
            final JSONObject json;
            try {
                json = executeDeviceCommand(acc.appToken, acc.uid, did, true);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
                return;
            }
            int code = json.optInt("code", -999);
            String msg = json.optString("msg", "");
            if (code == 0) {
                cb.onResult("成功 ✓", null);
            } else if (code == -99) {
                cb.onResult(null, "TOKEN_EXPIRED");
            } else if (code == -21) {
                cb.onResult(null, DEVICE_LOGIN_REJECTED_MESSAGE);
            } else if (code == -88) {
                cb.onResult(null, "未签约代扣协议，请在服务端完成签约后再使用");
            } else if (code == -87) {
                cb.onResult(null, "签约已过期，请重新签约");
            } else if (code == -52) {
                cb.onResult(null, "账户欠费，请充值后使用");
            } else if (code == -20) {
                cb.onResult(null, "未绑定一卡通账号，请先完成账户绑定");
            } else if (code == -19) {
                cb.onResult(null, "设备准备中，请稍后");
            } else if (code == -82) {
                cb.onResult(null, "需要支付");
            } else {
                cb.onResult(null, msg.isEmpty() ? "code=" + code : msg);
            }
        }).start();
    }

    /**
     * 使用调用时冻结的设备控制 Token 启动设备，避免异步请求期间切换当前账户后串用凭据。
     */
    public static void devStartWithToken(
            final String appToken,
            final String did,
            final TextCallback cb
    ) {
        devStartWithToken(appToken, "", did, cb);
    }

    /** uid 为空时先读取账号信息，再用该响应校准后的服务端时间签名。 */
    public static void devStartWithToken(
            final String appToken,
            final String uid,
            final String did,
            final TextCallback cb
    ) {
        new Thread(() -> {
            if (appToken == null || appToken.isEmpty()) {
                cb.onResult(null, "需要设备控制登录信息，请先在账户中添加");
                return;
            }
            final JSONObject json;
            try {
                json = executeDeviceCommand(appToken, uid, did, true);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
                return;
            }
            int code = json.optInt("code", -999);
            String msg = json.optString("msg", "");
            if (code == 0) {
                cb.onResult("成功 ✓", null);
            } else if (code == -99) {
                cb.onResult(null, "TOKEN_EXPIRED");
            } else if (code == -21) {
                cb.onResult(null, DEVICE_LOGIN_REJECTED_MESSAGE);
            } else if (code == -88) {
                cb.onResult(null, "未签约代扣协议，请在服务端完成签约后再使用");
            } else if (code == -87) {
                cb.onResult(null, "签约已过期，请重新签约");
            } else if (code == -52) {
                cb.onResult(null, "账户欠费，请充值后使用");
            } else if (code == -20) {
                cb.onResult(null, "未绑定一卡通账号，请先完成账户绑定");
            } else if (code == -19) {
                cb.onResult(null, "设备准备中，请稍后");
            } else if (code == -82) {
                cb.onResult(null, "需要支付");
            } else {
                cb.onResult(null, msg.isEmpty() ? "code=" + code : msg);
            }
        }).start();
    }

    public static void devEnd(Context ctx, final String did, final TextCallback cb) {
        Account account = AccountStore.getCurrent(ctx);
        if (account == null || !account.hasAppToken()) {
            cb.onResult(null, "请先完成设备登录");
            return;
        }
        devEndWithToken(account.appToken, account.uid, did, cb);
    }

    /** 使用调用时冻结的设备登录信息结束使用，不自动重试。 */
    public static void devEndWithToken(final String appToken, final String did, final TextCallback cb) {
        devEndWithToken(appToken, "", did, cb);
    }

    public static void devEndWithToken(final String appToken, final String uid, final String did, final TextCallback cb) {
        new Thread(() -> {
            final JSONObject json;
            try {
                json = executeDeviceCommand(appToken, uid, did, false);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
                return;
            }
            if (json == null) {
                cb.onResult(null, "未能确认停止结果，请检查设备状态后再操作");
                return;
            }
            int code = json.optInt("code", -999);
            if (code == 0) {
                cb.onResult("停止请求已发送，请等待设备结束与账单结算", null);
            } else if (code == -99) {
                cb.onResult(null, TokenValidity.Companion.expiredMessage(json, true));
            } else {
                cb.onResult(null, json.optString("msg", "停止失败（" + code + "）"));
            }
        }).start();
    }

    private static JSONObject executeDeviceCommand(String token, String uid, String did, boolean start)
            throws java.io.IOException, JSONException {
        String effectiveUid = uid == null ? "" : uid;
        if (effectiveUid.length() < 8 || appServerTimeOffsetMillis == 0L) {
            JSONObject info = new JSONObject(httpRawApp("GET", GATEWAY + "/acc/view-info",
                    null, token, "1,1", OfficialProtocol.APP));
            if (info.optInt("code", -999) != 0) {
                throw new java.io.IOException(info.optString("msg", "无法读取账号标识，不能签名"));
            }
            if (effectiveUid.length() < 8) {
                JSONObject data = info.optJSONObject("data");
                effectiveUid = data != null ? data.optString("id", "") : "";
            }
        }
        if (effectiveUid.length() < 8) {
            throw new java.io.IOException("无法签名：缺少账号标识，请重新完成用水登录");
        }
        java.util.LinkedHashMap<String, String> query = new java.util.LinkedHashMap<>();
        query.put("did", did);
        if (start) {
            query.put("upgrade", "true");
            query.put("ptype", "91");
            query.put("rcp", "false");
            query.put("cnt", "1");
        } else {
            query.put("rcp", "false");
        }
        long serverTime = System.currentTimeMillis() + appServerTimeOffsetMillis;
        String endpoint = start ? ProtocolSign.START : ProtocolSign.END;
        String sign = ProtocolSign.device(query, token, effectiveUid, endpoint, serverTime);
        if (sign == null) {
            throw new java.io.IOException("无法签名：缺少服务端时间或登录信息");
        }
        StringBuilder url = new StringBuilder(GATEWAY).append(start ? "/dev/start" : "/dev/end").append('?');
        boolean first = true;
        for (java.util.Map.Entry<String, String> entry : query.entrySet()) {
            if (!first) url.append('&');
            first = false;
            url.append(entry.getKey()).append('=').append(enc(entry.getValue()));
        }
        url.append("&sign=").append(enc(sign));
        return new JSONObject(httpRawApp("GET", url.toString(), null, token, "1,1", OfficialProtocol.APP));
    }

    /**
     * 查询设备实时状态（App 通道）。用于在运行中确认设备侧退出/待机。
     * GET /ui/app/dev/status?did=&more=false，响应中的 device 只含局部字段。
     */
    public static void deviceStatus(final String appToken, final String did, final JsonCallback cb) {
        new Thread(() -> {
            if (appToken == null || appToken.isEmpty()) {
                cb.onResult(null, "需要设备控制登录信息，请先在账户中添加");
                return;
            }
            final JSONObject json;
            try {
                String url = GATEWAY + "/ui/app/dev/status?did=" + enc(did) + "&more=false";
                String body = httpRawApp("GET", url, null, appToken, "1,1", OfficialProtocol.APP);
                json = new JSONObject(body);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
                return;
            }
            cb.onResult(json, null);
        }).start();
    }

    /** 添加或移除账户收藏设备。remove=true 表示移除。 */
    public static void deviceFavorite(Context ctx, final String did, final boolean remove,
                                      final TextCallback cb) {        Account acc = AccountStore.getCurrent(ctx);
        new Thread(() -> {
            if (acc == null || (!acc.hasToken() && !acc.hasAppToken())) {
                cb.onResult(null, "未登录");
                return;
            }
            boolean useApp = acc.hasAppToken();
            String token = useApp ? acc.appToken : acc.token;
            String appType = useApp ? "1,1" : "1,5";
            String url = GATEWAY + "/dev/favo?did=" + enc(did) + "&remove=" + remove;
            final JSONObject json;
            try {
                json = new JSONObject(httpRawApp("GET", url, null, token, appType));
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
                return;
            }
            int code = json.optInt("code", -999);
            if (code == 0) {
                cb.onResult(remove ? "已移除" : "已添加", null);
            } else if (code == -99) {
                cb.onResult(null, "TOKEN_EXPIRED");
            } else {
                String msg = json.optString("msg", "");
                cb.onResult(null, msg.isEmpty() ? "code=" + code : msg);
            }
        }).start();
    }

    // ====== 通用请求 ======

    private static void get(Context ctx, final String path, final JsonCallback cb) {
        new Thread(() -> {
            Account acc = AccountStore.getCurrent(ctx);
            String token = acc != null ? acc.token : "";
            final JSONObject result;
            try {
                String body = httpRaw("GET", GATEWAY + path, null, token);
                result = new JSONObject(body);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
                return;
            }
            cb.onResult(result, null);
        }).start();
    }

    private static void post(final String path, final JSONObject body, final String token,
                             final JsonCallback cb) {
        new Thread(() -> {
            final JSONObject result;
            try {
                String resp = httpRaw("POST", GATEWAY + path,
                        body != null ? body.toString() : null, token);
                result = new JSONObject(resp);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
                return;
            }
            cb.onResult(result, null);
        }).start();
    }

    private static void requestApp(final String method, final String path,
                                   final JSONObject body, final String appToken,
                                   final JsonCallback cb) {
        requestApp(method, path, body, appToken, OfficialProtocol.APP, cb);
    }

    private static void requestApp(final String method, final String path,
                                   final JSONObject body, final String appToken,
                                   final String version, final JsonCallback cb) {
        new Thread(() -> {
            final JSONObject result;
            try {
                String response = httpRawApp(
                        method,
                        GATEWAY + path,
                        body != null ? body.toString() : null,
                        appToken,
                        "1,1",
                        version
                );
                result = new JSONObject(response);
            } catch (java.io.IOException | JSONException e) {
                cb.onResult(null, e.getMessage());
                return;
            }
            cb.onResult(result, null);
        }).start();
    }

    private static String httpRaw(String method, String urlStr, String body, String token)
            throws java.io.IOException {
        return httpRawApp(method, urlStr, body, token, "1,5");
    }

    /** 同 httpRaw，但可指定 ApplicationType。 */
    private static String httpRawApp(String method, String urlStr, String body,
                                     String token, String appType) throws java.io.IOException {
        return httpRawApp(method, urlStr, body, token, appType,
                "1,1".equals(appType) ? OfficialProtocol.APP : OfficialProtocol.MINI_LOGIN);
    }

    private static String httpRawApp(String method, String urlStr, String body,
                                     String token, String appType, String version) throws java.io.IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "1,1".equals(appType) && OfficialProtocol.APP.equals(version)
                    ? OfficialProtocol.APP_UA : UA);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("ApplicationType", appType);
            // 服务端 API 版本，与本应用版本独立；与项目青龙脚本保持一致。
            c.setRequestProperty("VersionCode", version);
            c.setRequestProperty("Accept-Language", "zh-Hans-CN;q=1");
            if (token != null && !token.isEmpty()) {
                c.setRequestProperty("Authorization", token);
            }
            if (body != null) {
                c.setDoOutput(true);
                OutputStream os = c.getOutputStream();
                os.write(body.getBytes("UTF-8"));
                os.flush();
                os.close();
            }
            int http = c.getResponseCode();
            if ("1,1".equals(appType) && OfficialProtocol.APP.equals(version) && c.getDate() > 0L) {
                appServerTimeOffsetMillis = c.getDate() - System.currentTimeMillis();
            }
            BufferedReader rd = new BufferedReader(new InputStreamReader(
                    http >= 400 ? c.getErrorStream() : c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = rd.readLine()) != null) sb.append(line);
            rd.close();
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }
}
