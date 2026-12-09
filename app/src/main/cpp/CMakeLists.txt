cmake_minimum_required(VERSION 3.22.1)
project(syj_tun C)
add_library(syj_tun SHARED root_tun.c)
target_compile_options(syj_tun PRIVATE -Wall -Wextra -Werror)
