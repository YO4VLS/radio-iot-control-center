package ro.radioiot.propagationlab;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class AtlasIndex {
    // Conservative spherical envelope of the simulated circle, clipped to atlas extent.
    static List<String> cells(double latitude, double longitude, int radius, double earthRadius) {
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude) ||
                Math.abs(latitude)>90 || Math.abs(longitude)>180 ||
                radius<1500 || radius>150000 || !(earthRadius>6000000))
            throw new IllegalArgumentException();
        List<String> names = new ArrayList<>();
        if (latitude<42 || latitude>50 || longitude<19 || longitude>31) return names;
        double angle = radius / earthRadius;
        double dy = Math.toDegrees(angle);
        double dx = Math.toDegrees(Math.asin(Math.sin(angle)/Math.cos(Math.toRadians(latitude))));
        for (int y=43; y<=48; y++) {
            if (y>latitude+dy || y+1<latitude-dy) continue;
            for (int x=20; x<=29; x++) {
                if (x<=longitude+dx && x+1>=longitude-dx)
                    names.add(String.format(Locale.ROOT,"N%02dE%03d.geojson",y,x));
            }
        }
        return names;
    }
}
