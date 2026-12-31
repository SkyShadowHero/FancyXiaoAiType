cmake_minimum_required(VERSION 3.22.1)

project(fancypad_home_native CXX)

# 注入到 com.miui.home（Flutter/Dart AOT 桌面）里的最小补丁库。
# 进程启动 / Launcher 生命周期事件时若「解锁平板负一屏」开着，就定位 libapp.so
# 打补丁，并给 Flutter 引擎库装 GOT hook 防止冷页回收丢掉补丁页（无轮询）。
add_library(fancypad_home_native SHARED home_unlock.cpp)

target_compile_options(fancypad_home_native PRIVATE
    -O2
    -fvisibility=hidden
    -fno-exceptions
    -fno-rtti
    -Wall
    -Wextra
)

target_link_libraries(fancypad_home_native PRIVATE log z)
