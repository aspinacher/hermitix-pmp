package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.Rng;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/** 中文地址生成器：省市与区/路**成对**取值，避免出现「北京市·天河区」这类不真实的组合。 */
public final class AddressGenerator implements Generator {

    private record Region(String province, String city, String district, String road) {
    }

    private static final List<Region> REGIONS = List.of(
            new Region("北京市", "北京市", "海淀区", "中关村大街"),
            new Region("北京市", "北京市", "朝阳区", "建国路"),
            new Region("上海市", "上海市", "浦东新区", "世纪大道"),
            new Region("上海市", "上海市", "徐汇区", "漕溪北路"),
            new Region("广东省", "广州市", "天河区", "天河路"),
            new Region("广东省", "深圳市", "南山区", "科技园路"),
            new Region("浙江省", "杭州市", "西湖区", "文三路"),
            new Region("江苏省", "南京市", "鼓楼区", "中山北路"),
            new Region("四川省", "成都市", "武侯区", "人民南路"),
            new Region("湖北省", "武汉市", "洪山区", "珞喻路"),
            new Region("山东省", "青岛市", "市南区", "香港中路"),
            new Region("陕西省", "西安市", "雁塔区", "长安南路"));

    @Override
    public String type() {
        return "address";
    }

    @Override
    public Value generate(GenContext ctx) {
        Rng rng = ctx.rng();
        Region region = REGIONS.get(rng.nextInt(0, REGIONS.size()));
        int number = rng.nextInt(1, 999);
        return Value.of(region.province() + region.city() + region.district()
                + region.road() + number + "号");
    }

    /**
     * **无可配置参数**：省市从固定组合里随机取。
     *
     * <p>早先这里声明过 {@code city}（「限定城市（留空随机）」），但
     * {@link #generate} 只看 {@link #REGIONS}、从不读它——幽灵表单字段，
     * 用户填了不生效。已删除该声明。
     */
    @Override
    public List<ParamSpec> params() {
        return List.of();
    }
}
