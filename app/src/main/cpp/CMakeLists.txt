cmake_minimum_required(VERSION 3.22.1)
project(jpemu_bridge C CXX)

add_library(jpemu_bridge SHARED bridge.cpp)
target_compile_options(jpemu_bridge PRIVATE -Wall -O2)
# フォルダ名に空白があると、Windows ではコンパイラが短い名前（8.3 形式）で呼ばれて C++ の標準ライブラリが自動でつながらないので、明示的につなぐ
target_link_libraries(jpemu_bridge android log dl EGL GLESv3 aaudio c++_static c++abi)
