package com.a36.privacydisplay.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.a36.privacydisplay.R
import com.a36.privacydisplay.data.PrivacyPreferences
import com.a36.privacydisplay.databinding.ActivityAppPickerBinding
import com.a36.privacydisplay.databinding.ItemAppRowBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppPickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppPickerBinding
    private lateinit var prefs: PrivacyPreferences
    private val selectedPackages = mutableSetOf<String>()
    private var allApps: List<AppEntry> = emptyList()
    private val adapter = AppAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrivacyPreferences(this)
        selectedPackages.addAll(prefs.protectedApps)
        updateSaveButtonText()

        binding.recyclerApps.layoutManager = LinearLayoutManager(this)
        binding.recyclerApps.adapter = adapter

        binding.btnSaveApps.setOnClickListener {
            prefs.protectedApps = selectedPackages.toSet()
            finish()
        }

        binding.etSearchApps.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterList(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        loadLaunchableApps()
    }

    private fun loadLaunchableApps() {
        binding.progressApps.visibility = View.VISIBLE
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val pm = packageManager
                val queryIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val resolveList = pm.queryIntentActivities(queryIntent, PackageManager.MATCH_ALL)
                val unique = LinkedHashMap<String, AppEntry>()
                for (ri in resolveList) {
                    val pkg = ri.activityInfo?.packageName ?: continue
                    if (pkg == packageName || unique.containsKey(pkg)) continue
                    val label = ri.loadLabel(pm).toString()
                    val icon = runCatching { ri.loadIcon(pm) }.getOrNull()
                    unique[pkg] = AppEntry(label, pkg, icon)
                }
                unique.values.sortedWith(
                    compareByDescending<AppEntry> { it.packageName in selectedPackages }
                        .thenBy { it.label.lowercase() }
                )
            }
            allApps = loaded
            binding.progressApps.visibility = View.GONE
            filterList(binding.etSearchApps.text?.toString().orEmpty())
        }
    }

    private fun filterList(query: String) {
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            allApps
        } else {
            allApps.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        adapter.submit(filtered)
    }

    private fun updateSaveButtonText() {
        binding.btnSaveApps.text = getString(R.string.save_selection, selectedPackages.size)
    }

    data class AppEntry(
        val label: String,
        val packageName: String,
        val icon: Drawable?
    )

    inner class AppAdapter : RecyclerView.Adapter<AppAdapter.Holder>() {
        private var items: List<AppEntry> = emptyList()

        fun submit(newItems: List<AppEntry>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val b = ItemAppRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return Holder(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(items[position])
        }

        inner class Holder(private val b: ItemAppRowBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(entry: AppEntry) {
                b.tvAppName.text = entry.label
                b.tvPackageName.text = entry.packageName
                b.ivAppIcon.setImageDrawable(entry.icon)
                b.switchAppSelected.setOnCheckedChangeListener(null)
                b.switchAppSelected.isChecked = entry.packageName in selectedPackages

                b.root.setOnClickListener {
                    b.switchAppSelected.isChecked = !b.switchAppSelected.isChecked
                }
                b.switchAppSelected.setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedPackages.add(entry.packageName)
                    else selectedPackages.remove(entry.packageName)
                    updateSaveButtonText()
                }
            }
        }
    }
}
