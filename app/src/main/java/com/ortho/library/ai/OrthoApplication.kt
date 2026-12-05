package com.ortho.library.ai

import android.app.Application
import com.ortho.library.ai.data.LibraryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class OrthoApplication : Application() {
    lateinit var repository: LibraryRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = LibraryRepository(this)
        CoroutineScope(Dispatchers.IO).launch {
            repository.reconcile()
        }
    }
}
