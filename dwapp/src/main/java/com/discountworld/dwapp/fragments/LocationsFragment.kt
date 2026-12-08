package com.discountworld.dwapp.fragments

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.discountworld.discount.RedemptionCategory
import com.discountworld.discount.RedemptionMapPin
import com.discountworld.dwapp.R
import com.discountworld.dwapp.adapters.LocationCategoryAdapter
import com.discountworld.dwapp.databinding.FragmentLocationsBinding
import com.discountworld.dwapp.databinding.ItemMapInfoWindowBinding
import com.discountworld.dwapp.managers.SessionManager
import com.discountworld.dwapp.repositories.RedemptionRepository
import com.discountworld.dwapp.utils.fixImageUrl
import com.discountworld.dwapp.utils.makeDraggable
import com.discountworld.dwapp.utils.makeSupportCall
import com.discountworld.dwapp.viewmodels.LocationsUiState
import com.discountworld.dwapp.viewmodels.LocationsViewModel
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.infowindow.InfoWindow

class LocationsFragment : Fragment() {

    private var _binding: FragmentLocationsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: LocationsViewModel by viewModels()
    private val redemptionRepository = RedemptionRepository()
    private lateinit var sessionManager: SessionManager
    private var mapView: MapView? = null

    private var selectedCityId: Long = 1L
    private var selectedCategoryId: Long? = null

    private val customTileSource = object : XYTileSource(
        "CartoVoyager",
        0,
        19,
        256,
        ".png",
        arrayOf(
            "https://a.basemaps.cartocdn.com/rastertiles/voyager/",
            "https://b.basemaps.cartocdn.com/rastertiles/voyager/",
            "https://c.basemaps.cartocdn.com/rastertiles/voyager/"
        )
    ) {
        override fun getTileURLString(pMapTileIndex: Long): String {
            val z = MapTileIndex.getZoom(pMapTileIndex)
            val x = MapTileIndex.getX(pMapTileIndex)
            val y = MapTileIndex.getY(pMapTileIndex)
            return "${baseUrl}$z/$x/$y$mImageFilenameEnding"
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentLocationsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val ctx = requireContext()
        Configuration.getInstance().userAgentValue = "${ctx.packageName}/1.3.8"
        Configuration.getInstance().load(
            ctx,
            ctx.getSharedPreferences("osm_prefs", Context.MODE_PRIVATE)
        )

        sessionManager = SessionManager(ctx)
        loadInitialCityAndCategories()
        observeViewModel()

        binding.fabCallClick.makeDraggable()
        binding.fabCallClick.setOnClickListener {
            ctx.makeSupportCall()
        }

        mapView = binding.map
        mapView?.setTileSource(customTileSource)
        mapView?.setMultiTouchControls(true)

        loadMapPins()
    }

    override fun onResume() {
        super.onResume()
        mapView?.onResume()
    }

    override fun onPause() {
        super.onPause()
        mapView?.onPause()
    }

    private fun observeViewModel() {
        viewModel.uiState.observe(viewLifecycleOwner) { state ->
            when (state) {
                is LocationsUiState.Loading -> { }
                is LocationsUiState.Success -> {
                    renderMapPins(state.pins)
                }
                is LocationsUiState.Error -> { }
                LocationsUiState.Idle -> { }
            }
        }
    }

    private fun loadInitialCityAndCategories() {
        viewLifecycleOwner.lifecycleScope.launch {
            val savedCityId = sessionManager.getSelectedCityId()
            if (savedCityId != null) {
                selectedCityId = savedCityId
            } else {
                val cities = redemptionRepository.listCities()
                val defaultCity = cities?.find { it.sortOrder == 1 }
                    ?: cities?.minByOrNull { it.sortOrder }
                    ?: cities?.firstOrNull()
                defaultCity?.let {
                    selectedCityId = it.id
                    sessionManager.saveSelectedCityId(selectedCityId)
                }
            }

            val categories = redemptionRepository.listCategories() ?: emptyList()
            if (categories.isNotEmpty()) {
                selectedCategoryId = categories.first().id
            }
            setupCategoryRecyclerView(categories)
        }
    }

    private fun setupCategoryRecyclerView(categories: List<RedemptionCategory>) {
        binding.rvCategories.layoutManager =
            LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvCategories.adapter = LocationCategoryAdapter(categories) { category ->
            selectedCategoryId = category.id
            loadMapPins()
        }
    }

    private fun loadMapPins() {
        viewModel.loadMapPins(selectedCityId, selectedCategoryId)
    }

    private fun renderMapPins(pins: List<RedemptionMapPin>) {
        val map = mapView ?: return
        val ctx = context ?: return

        map.overlays.removeAll { it is Marker }

        if (pins.isEmpty()) {
            val karachi = GeoPoint(24.8607, 67.0011)
            map.controller.setZoom(12.0)
            map.controller.animateTo(karachi)
            map.invalidate()
            return
        }

        val defaultIconBitmap = createCustomPinWithImage(ctx, null)
        val defaultIcon = defaultIconBitmap?.let { BitmapDrawable(ctx.resources, it) }

        var minLat = Double.MAX_VALUE
        var maxLat = -Double.MAX_VALUE
        var minLon = Double.MAX_VALUE
        var maxLon = -Double.MAX_VALUE

        for (pin in pins) {
            val position = GeoPoint(pin.latitude, pin.longitude)
            val title = if (pin.branchName.isNotEmpty()) {
                "${pin.vendorTitle} - ${pin.branchName}"
            } else {
                pin.vendorTitle
            }

            val marker = Marker(map)
            marker.position = position
            marker.title = title
            marker.snippet = pin.address
            defaultIcon?.let { marker.icon = it }

            val customInfoWindow = object : InfoWindow(R.layout.item_map_info_window, map) {
                override fun onOpen(item: Any?) {
                    val infoBinding = ItemMapInfoWindowBinding.bind(mView)
                    val fullTitle = if (pin.branchName.isNotEmpty()) {
                        "${pin.vendorTitle} ${pin.branchName}"
                    } else {
                        pin.vendorTitle
                    }
                    infoBinding.tvVendorTitle.text = fullTitle
                    infoBinding.tvAddress.text = pin.address

                    mView.setOnClickListener {
                        val bundle = Bundle().apply {
                            putLong("vendor_id", pin.vendorId)
                            putLong("city_id", selectedCityId)
                        }
                        if (isAdded && findNavController().currentDestination?.id == R.id.nav_locations) {
                            findNavController().navigate(
                                R.id.action_nav_locations_to_nav_brand_detail,
                                bundle
                            )
                        }
                        close()
                    }
                }

                override fun onClose() {}
            }

            marker.infoWindow = customInfoWindow
            marker.relatedObject = pin
            map.overlays.add(marker)

            if (pin.latitude < minLat) minLat = pin.latitude
            if (pin.latitude > maxLat) maxLat = pin.latitude
            if (pin.longitude < minLon) minLon = pin.longitude
            if (pin.longitude > maxLon) maxLon = pin.longitude

            if (pin.vendorLogoUrl.isNotEmpty()) {
                Glide.with(ctx)
                    .asBitmap()
                    .load(pin.vendorLogoUrl.fixImageUrl())
                    .into(object : CustomTarget<Bitmap>() {
                        override fun onResourceReady(
                            resource: Bitmap,
                            transition: Transition<in Bitmap>?
                        ) {
                            if (!isAdded || _binding == null || mapView == null) return
                            val customPinWithLogo = createCustomPinWithImage(ctx, resource)
                            customPinWithLogo?.let {
                                marker.icon = BitmapDrawable(ctx.resources, it)
                                mapView?.invalidate()
                            }
                        }

                        override fun onLoadCleared(placeholder: Drawable?) {}
                    })
            }
        }

        if (pins.size == 1) {
            map.controller.setZoom(14.0)
            map.controller.animateTo(GeoPoint(pins[0].latitude, pins[0].longitude))
        } else {
            try {
                val boundingBox = BoundingBox(maxLat, maxLon, minLat, minLon)
                map.zoomToBoundingBox(boundingBox, false)
            } catch (_: Exception) {
                map.controller.setZoom(12.0)
                map.controller.animateTo(GeoPoint(pins[0].latitude, pins[0].longitude))
            }
        }
        map.invalidate()
    }

    private fun createCustomPinWithImage(context: Context, logoBitmap: Bitmap?): Bitmap? {
        val density = context.resources.displayMetrics.density
        val width = (46 * density).toInt()
        val height = (56 * density).toInt()
        val pinColor = ContextCompat.getColor(context, R.color.purple_primary)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val centerX = width / 2f
        val radius = width / 2f - (2 * density)
        val centerY = radius + (2 * density)

        val path = Path()
        val angleRad = Math.toRadians(40.0)
        val startX = (centerX + radius * Math.cos(angleRad)).toFloat()
        val startY = (centerY + radius * Math.sin(angleRad)).toFloat()
        val endX = (centerX - radius * Math.cos(angleRad)).toFloat()

        path.moveTo(endX, startY)
        path.lineTo(centerX, height.toFloat())
        path.lineTo(startX, startY)
        path.arcTo(
            centerX - radius,
            centerY - radius,
            centerX + radius,
            centerY + radius,
            40f,
            -260f,
            false
        )
        path.close()

        val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pinColor
            style = Paint.Style.FILL
        }
        canvas.drawPath(path, pinPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2 * density
        }
        canvas.drawPath(path, borderPaint)

        val whiteCircleRadius = radius * 0.72f
        val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(centerX, centerY, whiteCircleRadius, whitePaint)

        val innerCircleRadius = whiteCircleRadius * 0.88f
        val logoToDraw: Bitmap? = logoBitmap ?: run {
            val drawable = ContextCompat.getDrawable(context, R.drawable.ic_placeholder)
            drawable?.let {
                val size = (innerCircleRadius * 2).toInt()
                drawableToBitmap(it, size, size)
            }
        }

        if (logoToDraw != null) {
            drawCircularLogoOnCanvas(canvas, logoToDraw, centerX, centerY, innerCircleRadius)
        }

        return bitmap
    }

    private fun drawCircularLogoOnCanvas(
        canvas: Canvas,
        logoBitmap: Bitmap,
        centerX: Float,
        centerY: Float,
        targetRadius: Float
    ) {
        val diameter = (targetRadius * 2).toInt()
        if (diameter <= 0) return

        val scaled = Bitmap.createScaledBitmap(logoBitmap, diameter, diameter, true)
        val circularBitmap = Bitmap.createBitmap(diameter, diameter, Bitmap.Config.ARGB_8888)
        val circleCanvas = Canvas(circularBitmap)
        val clipPath = Path().apply {
            addCircle(diameter / 2f, diameter / 2f, targetRadius, Path.Direction.CW)
        }
        circleCanvas.clipPath(clipPath)
        circleCanvas.drawBitmap(
            scaled,
            0f,
            0f,
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        )

        canvas.drawBitmap(circularBitmap, centerX - targetRadius, centerY - targetRadius, null)
    }

    private fun drawableToBitmap(drawable: Drawable, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }

    override fun onDestroyView() {
        super.onDestroyView()
        mapView?.onDetach()
        mapView = null
        _binding = null
    }
}