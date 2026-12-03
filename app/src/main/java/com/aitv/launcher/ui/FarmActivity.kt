package com.aitv.launcher.ui

import android.app.Activity
import android.os.Bundle
import com.aitv.launcher.databinding.ActivityFarmBinding
import com.aitv.launcher.util.focusScale
import com.aitv.launcher.util.immersive
import com.aitv.launcher.util.keepScreenOn
import com.aitv.launcher.util.lightPageChrome

/** 开心农场占位页：先保留入口，玩法下个版本实现 */
class FarmActivity : Activity() {

    private lateinit var binding: ActivityFarmBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFarmBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        lightPageChrome()
        keepScreenOn()

        binding.btnFarmBack.focusScale(1.04f, 6f)
        binding.btnFarmBack.setOnClickListener { finish() }
        binding.btnFarmBack.post { binding.btnFarmBack.requestFocus() }
    }
}