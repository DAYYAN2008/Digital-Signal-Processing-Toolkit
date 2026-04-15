package com.dsptoolkit;

/**
 * Represents an immutable complex number with real and imaginary parts.
 * <p>
 * All arithmetic operations return new {@code Complex} instances, enabling
 * method chaining without side effects. This design is intentionally chosen
 * for DSP pipelines where intermediate results should never be mutated.
 * </p>
 *
 * <p>Example usage:</p>
 * <pre>{@code
 *   Complex a = new Complex(3, 4);
 *   Complex b = new Complex(1, -2);
 *   Complex result = a.add(b).multiply(new Complex(2, 0));
 *   double magnitude = result.abs();
 * }</pre>
 */
public final class Complex {

    private final double real;
    private final double imag;

    /**
     * Constructs a complex number with the given real and imaginary parts.
     *
     * @param real the real component
     * @param imag the imaginary component
     */
    public Complex(double real, double imag) {
        this.real = real;
        this.imag = imag;
    }

    /**
     * Constructs a purely real complex number (imaginary part is 0).
     *
     * @param real the real component
     */
    public Complex(double real) {
        this(real, 0.0);
    }

    /**
     * Returns the real part of this complex number.
     *
     * @return the real component
     */
    public double getReal() {
        return real;
    }

    /**
     * Returns the imaginary part of this complex number.
     *
     * @return the imaginary component
     */
    public double getImag() {
        return imag;
    }

    /**
     * Adds another complex number to this one.
     * <p>
     * Mathematically: {@code (a + bi) + (c + di) = (a+c) + (b+d)i}
     * </p>
     *
     * @param other the complex number to add
     * @return a new {@code Complex} representing the sum
     * @throws IllegalArgumentException if {@code other} is null
     */
    public Complex add(Complex other) {
        if (other == null) {
            throw new IllegalArgumentException("Cannot add null Complex number.");
        }
        return new Complex(this.real + other.real, this.imag + other.imag);
    }

    /**
     * Subtracts another complex number from this one.
     * <p>
     * Mathematically: {@code (a + bi) - (c + di) = (a-c) + (b-d)i}
     * </p>
     *
     * @param other the complex number to subtract
     * @return a new {@code Complex} representing the difference
     * @throws IllegalArgumentException if {@code other} is null
     */
    public Complex subtract(Complex other) {
        if (other == null) {
            throw new IllegalArgumentException("Cannot subtract null Complex number.");
        }
        return new Complex(this.real - other.real, this.imag - other.imag);
    }

    /**
     * Multiplies this complex number by another.
     * <p>
     * Uses the standard formula for complex multiplication:
     * {@code (a + bi)(c + di) = (ac - bd) + (ad + bc)i}
     * </p>
     *
     * @param other the complex number to multiply by
     * @return a new {@code Complex} representing the product
     * @throws IllegalArgumentException if {@code other} is null
     */
    public Complex multiply(Complex other) {
        if (other == null) {
            throw new IllegalArgumentException("Cannot multiply by null Complex number.");
        }
        double newReal = this.real * other.real - this.imag * other.imag;
        double newImag = this.real * other.imag + this.imag * other.real;
        return new Complex(newReal, newImag);
    }

    /**
     * Computes the magnitude (absolute value) of this complex number.
     * <p>
     * The magnitude is defined as {@code sqrt(real² + imag²)}, which represents
     * the Euclidean distance from the origin in the complex plane. In DSP contexts,
     * this corresponds to the amplitude of a frequency component after an FFT.
     * </p>
     * <p>
     * Uses {@link Math#hypot(double, double)} internally, which guards against
     * intermediate overflow/underflow for very large or very small values.
     * </p>
     *
     * @return the magnitude, always {@code >= 0}
     */
    public double abs() {
        return Math.hypot(real, imag);
    }

    /**
     * Computes the phase angle (argument) of this complex number in radians.
     * <p>
     * The phase is the angle θ in the polar representation {@code r·e^(iθ)},
     * computed as {@code atan2(imag, real)}. The result is in the range
     * {@code (-π, π]}. In DSP, this represents the phase offset of a
     * frequency component.
     * </p>
     *
     * @return the phase angle in radians
     */
    public double phase() {
        return Math.atan2(imag, real);
    }

    /**
     * Returns the complex conjugate of this number.
     * <p>
     * The conjugate of {@code a + bi} is {@code a - bi}. Useful in
     * autocorrelation and power spectral density computations.
     * </p>
     *
     * @return a new {@code Complex} representing the conjugate
     */
    public Complex conjugate() {
        return new Complex(real, -imag);
    }

    /**
     * Scales this complex number by a real-valued scalar.
     *
     * @param scalar the real-valued scaling factor
     * @return a new {@code Complex} scaled by the given factor
     */
    public Complex scale(double scalar) {
        return new Complex(real * scalar, imag * scalar);
    }

    @Override
    public String toString() {
        if (imag == 0) {
            return String.format("%.4f", real);
        }
        if (real == 0) {
            return String.format("%.4fi", imag);
        }
        String sign = imag > 0 ? "+" : "-";
        return String.format("%.4f %s %.4fi", real, sign, Math.abs(imag));
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof Complex other)) return false;
        return Double.compare(this.real, other.real) == 0
                && Double.compare(this.imag, other.imag) == 0;
    }

    @Override
    public int hashCode() {
        return Double.hashCode(real) * 31 + Double.hashCode(imag);
    }
}
