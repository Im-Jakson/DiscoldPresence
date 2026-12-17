// Thin JNI bridge between Discold and the Discord Social SDK (presence only, no account login).
// Rich presence goes through the Discord app installed on this phone.
#define DISCORDPP_IMPLEMENTATION
#include <discordpp.h>
#include <jni.h>
#include <android/log.h>
#include <memory>
#include <mutex>
#include <string>

#define TAG "DiscoldPresence"

namespace {
std::shared_ptr<discordpp::Client> g_client;
std::mutex g_mu;
std::string g_last = "no call yet";

void setLast(const std::string& s) {
    std::lock_guard<std::mutex> l(g_mu);
    g_last = s;
    __android_log_print(ANDROID_LOG_INFO, TAG, "%s", s.c_str());
}

std::string str(JNIEnv* env, jstring s) {
    if (!s) return "";
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string r(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return r;
}
}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL Java_com_discold_presence_Presence_nativeStart(JNIEnv*, jclass, jlong appId) {
    try {
        if (!g_client) g_client = std::make_shared<discordpp::Client>();
        g_client->SetApplicationId(static_cast<uint64_t>(appId));
        setLast("client ready");
        return JNI_TRUE;
    } catch (const std::exception& e) {
        setLast(std::string("start failed: ") + e.what());
        return JNI_FALSE;
    }
}

JNIEXPORT void JNICALL Java_com_discold_presence_Presence_nativeUpdate(
    JNIEnv* env, jclass, jstring name, jstring details, jstring state, jlong startMs, jboolean timer, jstring imageUrl) {
    if (!g_client) { setLast("update skipped: client not started"); return; }
    try {
        discordpp::Activity a;
        a.SetType(discordpp::ActivityTypes::Playing);
        a.SetStatusDisplayType(discordpp::StatusDisplayTypes::Name);
        std::string nm = str(env, name);
        if (!nm.empty()) a.SetName(nm);   // title line: the game itself, not the app name
        std::string dt = str(env, details);
        if (!dt.empty()) a.SetDetails(dt);
        std::string st = str(env, state);
        if (!st.empty()) a.SetState(st);
        std::string img = str(env, imageUrl);
        if (!img.empty()) {
            discordpp::ActivityAssets assets;
            assets.SetLargeImage(img);
            assets.SetLargeText(nm);
            a.SetAssets(assets);
        }
        if (timer && startMs > 0) {
            discordpp::ActivityTimestamps ts;
            ts.SetStart(static_cast<uint64_t>(startMs));
            a.SetTimestamps(ts);
        }
        g_client->UpdateRichPresence(std::move(a), [](discordpp::ClientResult r) {
            setLast(r.Successful() ? std::string("OK: presence sent") : "ERROR: " + r.Error());
        });
    } catch (const std::exception& e) {
        setLast(std::string("update failed: ") + e.what());
    }
}

JNIEXPORT void JNICALL Java_com_discold_presence_Presence_nativeClear(JNIEnv*, jclass) {
    if (!g_client) return;
    try {
        g_client->ClearRichPresence();
        setLast("OK: presence cleared");
    } catch (const std::exception& e) {
        setLast(std::string("clear failed: ") + e.what());
    }
}

JNIEXPORT void JNICALL Java_com_discold_presence_Presence_nativeTick(JNIEnv*, jclass) {
    discordpp::RunCallbacks();
}

JNIEXPORT jstring JNICALL Java_com_discold_presence_Presence_nativeLastResult(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> l(g_mu);
    return env->NewStringUTF(g_last.c_str());
}

}  // extern "C"
