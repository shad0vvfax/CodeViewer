package com.codeviewer

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.codeviewer.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val openDocument = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) openInViewer(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(
                left = systemBars.left,
                top = systemBars.top,
                right = systemBars.right,
                bottom = systemBars.bottom
            )
            insets
        }

        binding.pickButton.setOnClickListener {
            // Filter is best-effort; a lot of file pickers ignore custom
            // extensions, so we accept anything and detect at open time.
            openDocument.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
        }

        binding.pasteButton.setOnClickListener {
            binding.pasteContainer.visibility = View.VISIBLE
            binding.pasteInput.requestFocus()
        }

        binding.pasteOpen.setOnClickListener {
            val text = binding.pasteInput.text?.toString().orEmpty()
            if (text.isNotBlank()) {
                val name = when {
                    binding.langCs.isChecked -> "Pasted.cs"
                    binding.langCpp.isChecked -> "Pasted.cpp"
                    binding.langJava.isChecked -> "Pasted.java"
                    binding.langKt.isChecked -> "Pasted.kt"
                    binding.langPy.isChecked -> "Pasted.py"
                    binding.langGo.isChecked -> "Pasted.go"
                    binding.langRs.isChecked -> "Pasted.rs"
                    binding.langAsm.isChecked -> "Pasted.asm"
                    else -> "Pasted.vb"
                }
                ViewerActivity.startWithText(this, text, name)
            }
        }

        // Handle "Open with" from a file manager.
        intent?.data?.let { openInViewer(it) }
    }

    private fun openInViewer(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Non-persistable providers (e.g. downloads) - ignore.
        }
        ViewerActivity.startWithUri(this, uri)
    }
}
