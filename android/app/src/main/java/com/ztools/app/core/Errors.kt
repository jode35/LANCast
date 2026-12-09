package com.ztools.app.core

/** 面向用户的解析/下载错误，message 直接展示给用户 */
class ParseException(message: String) : Exception(message)
