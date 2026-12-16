cmake_minimum_required(VERSION 3.22.1)
project(discold_presence CXX)

# SDK_DIR is the extracted Discord Social SDK AAR (never committed, see .gitignore).
add_library(discord_partner_sdk SHARED IMPORTED)
set_target_properties(discord_partner_sdk PROPERTIES
    IMPORTED_LOCATION ${SDK_DIR}/jni/${ANDROID_ABI}/libdiscord_partner_sdk.so)

add_library(discold_presence SHARED discold_presence.cpp)
set_target_properties(discold_presence PROPERTIES CXX_STANDARD 20 CXX_STANDARD_REQUIRED ON)
target_include_directories(discold_presence PRIVATE ${SDK_DIR}/prefab/modules/discord_partner_sdk/include)
target_link_libraries(discold_presence discord_partner_sdk log)
