include(GNUInstallDirs)

# FREERDP_EXTERNAL_PATH points here; FreeRDP appends /${ANDROID_ABI}/ internally
set(DEPS_EXTERNAL_ROOT "${CMAKE_CURRENT_LIST_DIR}/../Studio/freeRDPCore/src/main/jniLibs")

# All external deps install into this ABI-scoped prefix
set(DEPS_INSTALL_DIR "${DEPS_EXTERNAL_ROOT}/${CMAKE_ANDROID_ARCH_ABI}")

# ---------------------------------------------------------------------------
# Prebuilt shortcut
#
# The jniLibs/<abi> prefix already contains a complete cross-compiled install
# (headers, .so files, CMake configs) from the full dependency build. When it
# is present we only need to compile the JNI glue and link against it, so skip
# the ExternalProject chain (OpenSSL, FFmpeg, FreeRDP ...) entirely.
# Pass -DUSE_PREBUILT_DEPS=OFF to force a from-scratch dependency build.
# ---------------------------------------------------------------------------
option(USE_PREBUILT_DEPS "Reuse the prebuilt prefix in jniLibs/<abi>" ON)

if(USE_PREBUILT_DEPS AND EXISTS "${DEPS_INSTALL_DIR}/${CMAKE_INSTALL_LIBDIR}/libfreerdp3.so")
  message(STATUS "Using prebuilt FreeRDP libs from ${DEPS_INSTALL_DIR}")

  # 用 INTERFACE + 绝对路径链接，而不是 SHARED IMPORTED。
  # SHARED IMPORTED 会被 AGP 复制进 build/intermediates/cxx/**/obj，与 jniLibs 里
  # 同一份 .so 撞成 "2 files found with path lib/<abi>/libfreerdp3.so" 的打包冲突；
  # 走 INTERFACE_LINK_LIBRARIES 只把路径交给链接器，不产生额外产物。
  add_library(freerdp3-lib INTERFACE IMPORTED GLOBAL)
  set_target_properties(
    freerdp3-lib PROPERTIES INTERFACE_INCLUDE_DIRECTORIES "${DEPS_INSTALL_DIR}/${CMAKE_INSTALL_INCLUDEDIR}/freerdp3"
                            INTERFACE_LINK_LIBRARIES "${DEPS_INSTALL_DIR}/${CMAKE_INSTALL_LIBDIR}/libfreerdp3.so"
  )

  add_library(freerdp-client3-lib INTERFACE IMPORTED GLOBAL)
  set_target_properties(
    freerdp-client3-lib
    PROPERTIES INTERFACE_INCLUDE_DIRECTORIES "${DEPS_INSTALL_DIR}/${CMAKE_INSTALL_INCLUDEDIR}/freerdp3"
               INTERFACE_LINK_LIBRARIES "${DEPS_INSTALL_DIR}/${CMAKE_INSTALL_LIBDIR}/libfreerdp-client3.so"
  )

  add_library(winpr3-lib INTERFACE IMPORTED GLOBAL)
  set_target_properties(
    winpr3-lib PROPERTIES INTERFACE_INCLUDE_DIRECTORIES "${DEPS_INSTALL_DIR}/${CMAKE_INSTALL_INCLUDEDIR}/winpr3"
                          INTERFACE_LINK_LIBRARIES "${DEPS_INSTALL_DIR}/${CMAKE_INSTALL_LIBDIR}/libwinpr3.so"
  )

  # 顶层 .so 副本已由完整的依赖构建生成并随 APK 打包，这里保持 target 名可用即可。
  add_custom_target(copyLibs COMMAND ${CMAKE_COMMAND} -E true)
  return()
endif()

option(WITH_OPENSSL "Build and enable OpenSSL" ON)
option(WITH_FFMPEG "Build and enable FFmpeg codec support" ON)
option(WITH_OPENH264 "Build and enable OpenH264 codec support" ON)
option(WITH_CJSON "Build cJSON for Azure AD (AAD) support" ON)
option(WITH_MEDIACODEC "Enable Android MediaCodec API" OFF)
option(WITH_OPUS "Build Opus audio codec" ON)
option(WITH_PNG "Build libpng image support" ON)
option(WITH_WEBP "Build libwebp image support" ON)
option(WITH_JPEG "Build libjpeg-turbo image support" ON)

set(ANDROID_CMAKE_ARGS
    -DCMAKE_TOOLCHAIN_FILE:FILEPATH=${CMAKE_TOOLCHAIN_FILE}
    -DANDROID_ABI:STRING=${CMAKE_ANDROID_ARCH_ABI}
    -DANDROID_PLATFORM:STRING=android-${NDK_API_LEVEL}
    -DANDROID_STL:STRING=c++_shared
    -DCMAKE_BUILD_TYPE:STRING=${CMAKE_BUILD_TYPE}
    -DCMAKE_MAKE_PROGRAM:FILEPATH=${CMAKE_MAKE_PROGRAM}
    -DBUILD_SHARED_LIBS:BOOL=ON
    -DCMAKE_INSTALL_PREFIX:PATH=${DEPS_INSTALL_DIR}
    -DCMAKE_INSTALL_LIBDIR:STRING=${CMAKE_INSTALL_LIBDIR}
    -DCMAKE_INSTALL_BINDIR:STRING=${CMAKE_INSTALL_BINDIR}
    -DCMAKE_INSTALL_DOCDIR:STRING=${CMAKE_INSTALL_DOCDIR}
    -DCMAKE_INSTALL_INCLUDEDIR:STRING=${CMAKE_INSTALL_INCLUDEDIR}
)

set(ANDROID_NATIVE_DEPS "")

if(WITH_OPENSSL)
  include(ExternalOpenSSL)
  list(APPEND ANDROID_NATIVE_DEPS openssl)
endif()

if(WITH_CJSON)
  include(ExternalCJSON)
  list(APPEND ANDROID_NATIVE_DEPS cjson)
endif()

if(WITH_OPENH264)
  include(ExternalOpenH264)
  list(APPEND ANDROID_NATIVE_DEPS openh264)
endif()

if(WITH_OPUS)
  include(ExternalOpus)
  list(APPEND ANDROID_NATIVE_DEPS opus)
endif()

if(WITH_PNG)
  include(ExternalLibPNG)
  list(APPEND ANDROID_NATIVE_DEPS libpng)
endif()

if(WITH_WEBP)
  include(ExternalWebP)
  list(APPEND ANDROID_NATIVE_DEPS webp)
endif()

if(WITH_JPEG)
  include(ExternalJpeg)
  list(APPEND ANDROID_NATIVE_DEPS jpeg)
endif()

if(WITH_FFMPEG)
  include(ExternalFFmpeg)
  list(APPEND ANDROID_NATIVE_DEPS ffmpeg)
endif()

include(ExternalUriparser)
list(APPEND ANDROID_NATIVE_DEPS uriparser)

# FreeRDP itself — DEPENDS on everything above.
# Also defines IMPORTED targets: freerdp3-lib, freerdp-client3-lib, winpr3-lib
include(ExternalFreeRDP)

add_custom_target(
  copyLibs ${CMAKE_COMMAND} -E copy_directory "${DEPS_INSTALL_DIR}/${CMAKE_INSTALL_LIBDIR}" ${DEPS_INSTALL_DIR}
  DEPENDS freerdp
)
