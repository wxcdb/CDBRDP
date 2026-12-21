#----------------------------------------------------------------
# Generated CMake target import file for configuration "RelWithDebInfo".
#----------------------------------------------------------------

# Commands may need to know the format version.
set(CMAKE_IMPORT_FILE_VERSION 1)

# Import target "cjson" for configuration "RelWithDebInfo"
set_property(TARGET cjson APPEND PROPERTY IMPORTED_CONFIGURATIONS RELWITHDEBINFO)
set_target_properties(cjson PROPERTIES
  IMPORTED_LOCATION_RELWITHDEBINFO "C:/dev/root/CDBRDP/client/Android/Studio/freeRDPCore/src/main/jniLibs/arm64-v8a/lib/libcjson.so"
  IMPORTED_SONAME_RELWITHDEBINFO "libcjson.so"
  )

list(APPEND _cmake_import_check_targets cjson )
list(APPEND _cmake_import_check_files_for_cjson "C:/dev/root/CDBRDP/client/Android/Studio/freeRDPCore/src/main/jniLibs/arm64-v8a/lib/libcjson.so" )

# Commands beyond this point should not need to know the version.
set(CMAKE_IMPORT_FILE_VERSION)
