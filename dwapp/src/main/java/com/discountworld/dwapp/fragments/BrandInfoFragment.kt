package com.discountworld.dwapp.fragments

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.discountworld.discount.RedemptionBranch
import com.discountworld.discount.RedemptionVendorDetail
import com.discountworld.dwapp.R
import com.discountworld.dwapp.adapters.BrandBranchesAdapter
import com.discountworld.dwapp.databinding.FragmentBrandInfoBinding
import com.discountworld.dwapp.managers.SessionManager
import com.discountworld.dwapp.utils.fixImageUrl
import com.discountworld.dwapp.utils.loadImageWithShimmer
import com.discountworld.dwapp.viewmodels.BrandInfoState
import com.discountworld.dwapp.viewmodels.BrandInfoViewModel
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.BoundingBox
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker

class BrandInfoFragment : Fragment() {

    private var _binding: FragmentBrandInfoBinding? = null
    private val binding get() = _binding!!

    private val viewModel: BrandInfoViewModel by viewModels()
    private lateinit var sessionManager: SessionManager

    private var branchesList: List<RedemptionBranch> = emptyList()
    private var vendorTitle: String = "PizzaHut"
    private var vendorLogoUrl: String = ""
    private var mapView: MapView? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        // IMPORTANT: osmdroid configuration MUST be loaded BEFORE inflating the layout!
        val ctx = requireContext().applicationContext
        Configuration.getInstance().userAgentValue = "DiscountWorldApp/1.3.8"
        
        // Prevent osmdroid from trying to write to external storage (which causes crashes on Android 10+)
        val basePath = java.io.File(ctx.cacheDir.absolutePath, "osmdroid")
        basePath.mkdirs()
        Configuration.getInstance().osmdroidBasePath = basePath
        
        val tileCache = java.io.File(Configuration.getInstance().osmdroidBasePath.absolutePath, "tile")
        tileCache.mkdirs()
        Configuration.getInstance().osmdroidTileCache = tileCache

        Configuration.getInstance().load(ctx, ctx.getSharedPreferences("osm_prefs", Context.MODE_PRIVATE))

        _binding = FragmentBrandInfoBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        sessionManager = SessionManager(requireContext())

        val vendorId = arguments?.getLong("vendor_id", -1L) ?: -1L
        val cityIdArg = arguments?.getLong("city_id", -1L) ?: -1L
        val selectedCityId = if (cityIdArg != -1L) cityIdArg else sessionManager.getSelectedCityId()
        val isEcommerceArg = arguments?.getBoolean("is_ecommerce", false) ?: false

        updateMapVisibility(isEcommerceArg)
        observeViewModel()

        if (vendorId != -1L) {
            val effectiveCityId = selectedCityId ?: 1L
            viewModel.loadBrandInfo(vendorId, effectiveCityId)
        } else {
            setupFallbackData()
        }

        setupClickListeners()
        
        mapView = binding.mapInfoFragment
        mapView?.setTileSource(TileSourceFactory.MAPNIK)
        mapView?.setMultiTouchControls(true)
    }

    private fun updateMapVisibility(isEcommerce: Boolean) {
        val visibility = if (isEcommerce) View.GONE else View.VISIBLE
//        binding.tvMapLabel.visibility = visibility
        binding.cvMapCard.visibility = visibility
        binding.vDivider2.visibility = visibility
        binding.tvAddressHeader.visibility = visibility
        binding.rvBranches.visibility = visibility
    }

    private fun observeViewModel() {
        viewModel.brandInfoState.observe(viewLifecycleOwner) { state ->
            when (state) {
                is BrandInfoState.Loading -> { }
                is BrandInfoState.Success -> {
                    bindVendorData(state.vendorDetail)
                }
                is BrandInfoState.Error -> {
                    Toast.makeText(requireContext(), state.message, Toast.LENGTH_SHORT).show()
                    setupFallbackData()
                }
                BrandInfoState.Idle -> { }
            }
        }
    }

    private fun bindVendorData(vendor: RedemptionVendorDetail) {
        val isEcommerce = vendor.ecommerce || arguments?.getBoolean("is_ecommerce", false) == true
        updateMapVisibility(isEcommerce)

        vendorTitle = vendor.title.ifEmpty { vendor.companyName.ifEmpty { "PizzaHut" } }
        binding.tvHeaderTitle.text = vendorTitle

        if (vendor.logoUrl.isNotEmpty()) {
            vendorLogoUrl = vendor.logoUrl
            binding.ivBrandLogo.loadImageWithShimmer(vendor.logoUrl)
        }

        if (vendor.description.isNotEmpty()) {
            binding.tvDescription.text = vendor.description
        }

        if (vendor.termsAndConditions.isNotEmpty()) {
            binding.vDivider4.visibility = View.VISIBLE
            binding.tvTermsHeader.visibility = View.VISIBLE
            binding.llTermsContainer.visibility = View.VISIBLE
            binding.tvTermsList.visibility = View.VISIBLE
            binding.tvTermsList.text = vendor.termsAndConditions
        } else {
            binding.vDivider4.visibility = View.GONE
            binding.tvTermsHeader.visibility = View.GONE
            binding.llTermsContainer.visibility = View.GONE
            binding.tvTermsList.visibility = View.GONE
        }

        // Phone Number
        val phone = vendor.headOfficeNumber.ifEmpty {
            arguments?.getString("vendor_phone")?.ifEmpty { null }
                ?: vendor.branchesList.firstOrNull { it.phoneNumber.isNotEmpty() }?.phoneNumber
                ?: ""
        }
        if (phone.isNotEmpty()) {
            binding.vDivider3.visibility = View.VISIBLE
            binding.tvPhoneHeader.visibility = View.VISIBLE
            binding.llPhoneContainer.visibility = View.VISIBLE
            binding.tvPhoneNumber.text = phone
            binding.llPhoneContainer.setOnClickListener {
                try {
                    val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))
                    startActivity(intent)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        } else {
            binding.vDivider3.visibility = View.GONE
            binding.tvPhoneHeader.visibility = View.GONE
            binding.llPhoneContainer.visibility = View.GONE
        }

        // Website URL
        val websiteUrl = vendor.socialLinksList.firstOrNull {
            it.platform.equals("website", ignoreCase = true) || it.url.startsWith("http") || it.url.contains("www.")
        }?.url ?: arguments?.getString("website_url")

        if (!websiteUrl.isNullOrEmpty()) {
            var formattedUrl = websiteUrl.trim()
            if (!formattedUrl.startsWith("http://") && !formattedUrl.startsWith("https://")) {
                formattedUrl = "https://$formattedUrl"
            }
            binding.tvWebsiteHeader.visibility = View.VISIBLE
            binding.llWebsiteContainer.visibility = View.VISIBLE
            binding.tvWebsiteUrl.visibility = View.VISIBLE
            binding.tvWebsiteUrl.text = formattedUrl
            binding.llWebsiteContainer.setOnClickListener {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(formattedUrl))
                    startActivity(intent)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        } else {
            binding.tvWebsiteHeader.visibility = View.GONE
            binding.llWebsiteContainer.visibility = View.GONE
            binding.tvWebsiteUrl.visibility = View.GONE
        }

        if (vendor.branchesList.isNotEmpty()) {
            branchesList = vendor.branchesList
            setupBranchesList(branchesList)
            showBranchesOnMap()
        } else {
            setupFallbackBranches()
        }
    }

    private fun setupFallbackData() {
        binding.tvHeaderTitle.text = ""
        binding.tvDescription.text = ""

        val fallbackPhone = arguments?.getString("vendor_phone") ?: ""
        if (fallbackPhone.isNotEmpty()) {
            binding.vDivider3.visibility = View.VISIBLE
            binding.tvPhoneHeader.visibility = View.VISIBLE
            binding.llPhoneContainer.visibility = View.VISIBLE
            binding.tvPhoneNumber.text = fallbackPhone
            binding.llPhoneContainer.setOnClickListener {
                try {
                    val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$fallbackPhone"))
                    startActivity(intent)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        } else {
            binding.vDivider3.visibility = View.GONE
            binding.tvPhoneHeader.visibility = View.GONE
            binding.llPhoneContainer.visibility = View.GONE
        }

        val fallbackWebsite = arguments?.getString("website_url") ?: ""
        if (fallbackWebsite.isNotEmpty()) {
            binding.tvWebsiteHeader.visibility = View.VISIBLE
            binding.llWebsiteContainer.visibility = View.VISIBLE
            binding.tvWebsiteUrl.visibility = View.VISIBLE
            binding.tvWebsiteUrl.text = fallbackWebsite
            binding.llWebsiteContainer.setOnClickListener {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackWebsite))
                    startActivity(intent)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        } else {
            binding.tvWebsiteHeader.visibility = View.GONE
            binding.llWebsiteContainer.visibility = View.GONE
            binding.tvWebsiteUrl.visibility = View.GONE
        }
    }

    private fun setupFallbackBranches() {
        branchesList = emptyList()
        setupBranchesList(emptyList())
    }

    override fun onResume() {
        super.onResume()
        mapView?.onResume()
    }

    override fun onPause() {
        super.onPause()
        mapView?.onPause()
    }

    private fun setupBranchesList(branches: List<RedemptionBranch>) {
        val adapter = BrandBranchesAdapter(
            branches = branches,
            onBranchClick = { branch ->
                if (branch.latitude != 0.0 && branch.longitude != 0.0) {
                    mapView?.controller?.animateTo(
                        GeoPoint(branch.latitude, branch.longitude),
                        16.0,
                        1000L
                    )
                }
            }
        )
        binding.rvBranches.layoutManager = LinearLayoutManager(requireContext())
        binding.rvBranches.adapter = adapter
    }

    private fun setupClickListeners() {
        binding.ivBack.setOnClickListener {
            findNavController().navigateUp()
        }
    }

    private fun showBranchesOnMap() {
        val map = mapView ?: return
        val ctx = context ?: return
        map.overlays.removeAll { it is Marker }

        if (branchesList.isEmpty()) return

        val defaultIconBitmap = createCustomPinWithImage(ctx, null)
        val defaultIcon = defaultIconBitmap?.let { BitmapDrawable(ctx.resources, it) }
        var minLat = Double.MAX_VALUE
        var maxLat = -Double.MAX_VALUE
        var minLon = Double.MAX_VALUE
        var maxLon = -Double.MAX_VALUE
        var hasValidLocation = false
        val markers = mutableListOf<Marker>()

        for (branch in branchesList) {
            if (branch.latitude != 0.0 && branch.longitude != 0.0) {
                val position = GeoPoint(branch.latitude, branch.longitude)
                val title = if (branch.name.isNotEmpty()) "${vendorTitle} - ${branch.name}" else vendorTitle

                val marker = Marker(map)
                marker.position = position
                marker.title = title
                marker.snippet = branch.address
                
                defaultIcon?.let {
                    marker.icon = it
                }

                map.overlays.add(marker)
                markers.add(marker)

                if (branch.latitude < minLat) minLat = branch.latitude
                if (branch.latitude > maxLat) maxLat = branch.latitude
                if (branch.longitude < minLon) minLon = branch.longitude
                if (branch.longitude > maxLon) maxLon = branch.longitude
                hasValidLocation = true
            }
        }

        if (vendorLogoUrl.isNotEmpty()) {
            Glide.with(ctx)
                .asBitmap()
                .load(vendorLogoUrl.fixImageUrl())
                .into(object : CustomTarget<Bitmap>() {
                    override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                        val customPinWithLogo = createCustomPinWithImage(ctx, resource)
                        customPinWithLogo?.let {
                            val drawableIcon = BitmapDrawable(ctx.resources, it)
                            for (marker in markers) {
                                marker.icon = drawableIcon
                            }
                            map.invalidate()
                        }
                    }

                    override fun onLoadCleared(placeholder: Drawable?) {}
                })
        }

        if (hasValidLocation) {
            try {
                if (branchesList.size == 1) {
                    val branch = branchesList.first { it.latitude != 0.0 && it.longitude != 0.0 }
                    map.controller.setZoom(14.0)
                    map.controller.setCenter(GeoPoint(branch.latitude, branch.longitude))
                } else {
                    val boundingBox = BoundingBox(maxLat, maxLon, minLat, minLon)
                    map.zoomToBoundingBox(boundingBox, false)
                }
            } catch (e: Exception) {
                e.printStackTrace()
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
        circleCanvas.drawBitmap(scaled, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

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
        _binding = null
    }
}
