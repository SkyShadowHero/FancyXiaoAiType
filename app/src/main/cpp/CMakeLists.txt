cmake_minimum_required(VERSION 3.22.1)

project(fancypad_home_native CXX)

# 注入到 com.miui.home（Flutter/Dart AOT 桌面）里的最小补丁库。
# 没有任何 JNI / STL 依赖：进程启动时若「解锁平板负一屏」开着，就等 libapp.so
# 映射进来，然后把 canInterceptTouch / _findActiveController 的三处分支改成放行。
add_library(fancypad_home_native SHARED home_unlock.cpp)

target_compile_options(fancypad_home_native PRIVATE
    -O2
    -fvisibility=hidden
    -fno-exceptions
    -fno-rtti
    -Wall
    -Wextra
)

target_link_libraries(fancypad_home_native PRIVATE log)
