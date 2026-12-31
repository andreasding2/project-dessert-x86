// SPDX-License-Identifier: GPL-2.0
/* For tools/qemu_tablet_wake_test.py: while the PC wakes up, call the test table's method TRIG, which sends "event" to the Intel virtual
 * buttons (INT33D6), as the firmware of some 2-in-1 laptops does by itself. */
#include <linux/acpi.h>
#include <linux/delay.h>
#include <linux/module.h>
#include <linux/platform_device.h>

static int event;
module_param(event, int, 0600);
MODULE_PARM_DESC(event, "the number to send at the next wake, 0 = nothing");
static struct platform_device *pdev;

static int trig_resume_early(struct device *dev)
{
	acpi_status st;

	if (!event)
		return 0;
	st = acpi_execute_simple_method(NULL, "\\_SB.VBTN.TRIG", event);
	msleep(100);		/* the handler runs in a queue of its own; it has to come before the drivers' resume */
	pr_info("tablet_wake_test: sent 0x%x, %s\n", event, acpi_format_exception(st));
	return 0;
}

static const struct dev_pm_ops trig_pm = { .resume_early = trig_resume_early };
static struct platform_driver trig = { .driver = { .name = "tablet_wake_test", .pm = &trig_pm } };

static int __init trig_init(void)
{
	int err = platform_driver_register(&trig);

	if (err)
		return err;
	pdev = platform_device_register_simple("tablet_wake_test", -1, NULL, 0);
	if (IS_ERR(pdev)) {
		platform_driver_unregister(&trig);
		return PTR_ERR(pdev);
	}
	return 0;
}

static void __exit trig_exit(void)
{
	platform_device_unregister(pdev);
	platform_driver_unregister(&trig);
}
module_init(trig_init);
module_exit(trig_exit);
MODULE_DESCRIPTION("Sends an Intel virtual button event during a resume");
MODULE_LICENSE("GPL");
