package com.github.catvod.utils;

/** TVBox Dialog 兼容占位：第三方 jar 只用它作为回调参数类型。 */
public class Dialog {

    /** 不定义抽象方法，避免与 jar 内匿名实现的方法数量不一致。 */
    public interface Callback {
    }
}
