package it;

/** A city. */
@Named("Zuerich")
public class City {

    public String name() {
        return new CityName().get();
    }

    public int distance(int kilometers) {
        return kilometers;
    }
}
