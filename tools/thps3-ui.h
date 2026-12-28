#pragma once
#include <jni.h>
#include <string>

namespace thps3ui {
// Only called on the overlay GL thread, inside a JNI callback.
extern thread_local JNIEnv* env;
extern thread_local jobject view;
void Copy(const std::string& code);
std::string Paste();
void Exit();
void Navigation(bool& left,bool& right,bool& back,float& scroll);
}
