/* DESSERT: a view of one layer of one size */
static void
dessert_layer_view(struct radv_device *device, struct radv_image *image, VkFormat format, VkImageAspectFlags aspect,
                   VkImageUsageFlags2KHR usage, uint32_t level, uint32_t layer, struct radv_image_view *view)
{
   const VkImageViewUsage2CreateInfoKHR usage_info = {
      .sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_USAGE_2_CREATE_INFO_KHR,
      .usage = usage,
   };
   const VkImageViewCreateInfo info = {
      .sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO,
      .pNext = &usage_info,
      .flags = VK_IMAGE_VIEW_CREATE_DRIVER_INTERNAL_BIT_MESA,
      .image = radv_image_to_handle(image),
      .viewType = VK_IMAGE_VIEW_TYPE_2D_ARRAY,
      .format = format,
      .subresourceRange = {aspect, level, 1, layer, 1},
   };
   radv_image_view_init(view, device, &info, NULL);
}

