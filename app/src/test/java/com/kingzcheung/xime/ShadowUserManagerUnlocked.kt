package com.kingzcheung.xime

import android.os.UserManager
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowUserManager

/**
 * 单测默认已解锁（A2：生产代码不再用 Class.forName 认 Robolectric）。
 * 锁屏用例在 @Before 设 DirectBoot.unlockedOverrideForTest=false、@After 恢复，
 * override 在 DirectBoot 里优先于 UserManager，所以这里恒 true 不影响锁屏用例。
 */
@Implements(UserManager::class)
class ShadowUserManagerUnlocked : ShadowUserManager() {
    @Implementation
    override fun isUserUnlocked(): Boolean = true
}
