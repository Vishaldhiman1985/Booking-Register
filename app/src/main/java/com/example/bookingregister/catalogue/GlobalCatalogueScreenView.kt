package com.example.bookingregister.catalogue

import android.content.Context
import android.graphics.Typeface
import android.text.InputFilter
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class GlobalCataloguePage(val title: String, val subtitle: String,
    val rows: List<GlobalCatalogueRow>)
internal class GlobalCatalogueViewModel(private val worker: CoroutineDispatcher = Dispatchers.Default) : ViewModel() {
    private var hierarchy: GlobalCatalogueHierarchy? = null
    private val mutable = MutableStateFlow<GlobalCataloguePage?>(null)
    val page = mutable.asStateFlow()
    private val failure = MutableStateFlow(false)
    val failed = failure.asStateFlow()
    private var loading = false
    var path = GlobalCataloguePath()
        private set
    var query = ""
        private set
    private data class Frame(val path: GlobalCataloguePath, val query: String, val position: Int, val offset: Int)
    private val history = ArrayDeque<Frame>()
    var position = 0
    var offset = 0

    fun open(context: Context) {
        if (hierarchy != null || loading) return
        loading = true
        failure.value = false
        val app = context.applicationContext
        viewModelScope.launch {
            try {
                hierarchy = withContext(worker) { GlobalCatalogueHierarchy(CatalogueSeed.load(app)) }
                publish()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure.value = true }
            finally { loading = false }
        }
    }
    private fun publish() {
        val model = hierarchy ?: return
        mutable.value = GlobalCataloguePage(model.title(path), model.subtitle(path),model.rows(path,query))
    }
    fun search(value: String) {
        if (value == query) return
        query = value.take(100); position = 0; offset = 0; publish()
    }
    fun enter(next: GlobalCataloguePath) {
        if (hierarchy == null) return
        history.addLast(Frame(path,query,position,offset))
        path = next; query = ""; position = 0; offset = 0; publish()
    }
    fun back(): Boolean {
        val old = history.removeLastOrNull() ?: return false
        path = old.path; query = old.query; position = old.position; offset = old.offset; publish()
        return true
    }
}

/** One native destination, backed by the immutable reference master; no synthetic property writes. */
internal class GlobalCatalogueScreenView(private val host: AppCompatActivity,
    private val vm: GlobalCatalogueViewModel = ViewModelProvider(host)[GlobalCatalogueViewModel::class.java]
) : LinearLayout(host) {
    private fun dp(n:Int) = (n * resources.displayMetrics.density).toInt()
    private val heading = TextView(host).apply { textSize=22f; setTypeface(null,Typeface.BOLD) }
    private val subtitle = TextView(host).apply { textSize=14f }
    private val back = Button(host).apply { text="Back"; minHeight=dp(48) }
    private val search = EditText(host).apply {
        isSingleLine=true; minimumHeight=dp(48); filters=arrayOf(InputFilter.LengthFilter(100))
    }
    private val allGroups = Button(host).apply { text="Browse all item groups"; minHeight=dp(48) }
    private val retry = Button(host).apply { text="Retry"; visibility=GONE }
    private val list = RecyclerView(host)
    private val manager = LinearLayoutManager(host)
    private var binding = false
    private var rendered: GlobalCataloguePage? = null
    private val adapter = Rows { row ->
        if (row in (vm.page.value?.rows.orEmpty())) {
            row.next?.let(vm::enter) ?: MaterialAlertDialogBuilder(host)
                .setTitle(row.name).setMessage(row.detail.orEmpty())
                .setPositiveButton(android.R.string.ok,null).show()
        }
    }
    init {
        orientation=VERTICAL
        setPadding(dp(16),dp(8),dp(16),dp(8))
        addView(back)
        addView(heading)
        addView(subtitle)
        addView(search)
        addView(retry)
        list.layoutManager=manager
        list.adapter=adapter
        addView(list,LayoutParams(-1,0,1f))
        addView(allGroups)
        back.setOnClickListener { vm.back() }
        allGroups.setOnClickListener { vm.enter(GlobalCataloguePath(allGroups=true)) }
        retry.setOnClickListener { vm.open(host) }
        search.doAfterTextChanged { if (!binding) vm.search(it?.toString().orEmpty()) }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx:Int,dy:Int) {
                if (rendered != vm.page.value) return
                val position = manager.findFirstVisibleItemPosition()
                val child = manager.findViewByPosition(position) ?: return
                if (position >= 0) { vm.position=position; vm.offset=manager.getDecoratedTop(child)-list.paddingTop }
            }
        })
        heading.text="Global Catalog"
        subtitle.text="Loading catalogue…"
        back.visibility=GONE; allGroups.visibility=GONE
        host.lifecycleScope.launch {
            host.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.page.collect { it?.let(::render) } }
                launch { vm.failed.collect { failed ->
                    retry.visibility=if(failed) VISIBLE else GONE
                    if(failed) subtitle.text="Catalogue could not load."
                } }
            }
        }
    }
    fun open() = vm.open(host)
    fun backWithin(): Boolean = vm.back()
    private fun render(page: GlobalCataloguePage) {
        heading.text=page.title
        subtitle.text=if(page.rows.isEmpty()) page.subtitle+" · No matching entries" else page.subtitle
        back.visibility=if(vm.path.level==GlobalCatalogueLevel.CATEGORIES) GONE else VISIBLE
        allGroups.visibility=if(vm.path.level==GlobalCatalogueLevel.CATEGORIES) VISIBLE else GONE
        search.hint=when(vm.path.level) {
            GlobalCatalogueLevel.CATEGORIES -> "Search categories"
            GlobalCatalogueLevel.TYPES -> "Search expense types"
            GlobalCatalogueLevel.GROUPS -> "Search item groups"
            GlobalCatalogueLevel.ITEMS -> "Search items"
        }
        binding=true
        if(search.text.toString()!=vm.query) search.setText(vm.query)
        binding=false
        val position=vm.position; val offset=vm.offset
        rendered=null
        adapter.submitList(page.rows) {
            if(vm.page.value==page) {
                if(page.rows.isNotEmpty()) manager.scrollToPositionWithOffset(position.coerceIn(0,page.rows.lastIndex),offset)
                rendered=page
            }
        }
    }
    private class Rows(private val select:(GlobalCatalogueRow)->Unit) : ListAdapter<GlobalCatalogueRow,Rows.Holder>(
        object:DiffUtil.ItemCallback<GlobalCatalogueRow>() {
            override fun areItemsTheSame(a:GlobalCatalogueRow,b:GlobalCatalogueRow)=a.id==b.id
            override fun areContentsTheSame(a:GlobalCatalogueRow,b:GlobalCatalogueRow)=a==b
        }) {
        class Holder(val row:LinearLayout,val title:TextView,val subtitle:TextView):RecyclerView.ViewHolder(row)
        override fun onCreateViewHolder(parent:ViewGroup,viewType:Int):Holder {
            val density=parent.resources.displayMetrics.density
            fun dp(n:Int)=(n*density).toInt()
            val row=LinearLayout(parent.context).apply {
                orientation=VERTICAL; minimumHeight=dp(72); setPadding(dp(12),dp(10),dp(12),dp(10))
                layoutParams=RecyclerView.LayoutParams(-1,-2)
                isClickable=true; isFocusable=true
                val a=android.util.TypedValue()
                if(context.theme.resolveAttribute(android.R.attr.selectableItemBackground,a,true)) setBackgroundResource(a.resourceId)
            }
            val title=TextView(parent.context).apply { textSize=16f; setTypeface(null,Typeface.BOLD) }
            val subtitle=TextView(parent.context).apply { textSize=13f }
            row.addView(title); row.addView(subtitle)
            return Holder(row,title,subtitle)
        }
        override fun onBindViewHolder(holder:Holder,position:Int) {
            val item=getItem(position)
            holder.title.text=item.name + if(item.next!=null) "  ›" else ""
            holder.subtitle.text=item.subtitle
            holder.row.setOnClickListener { select(item) }
        }
    }
}
