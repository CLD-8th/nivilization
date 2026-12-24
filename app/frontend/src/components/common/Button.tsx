
import type { ButtonHTMLAttributes } from "react";
import "./Button.css";

interface ButtonProps
    extends ButtonHTMLAttributes<HTMLButtonElement> {
    variant?: "primary" | "secondary" | "danger";
}

function Button({
                    variant = "primary",
                    className = "",
                    children,
                    type = "button",
                    ...props
                }: ButtonProps) {
    return (
        <button
            type={type}
            className={`btn btn-${variant} ${className}`}
            {...props}
        >
            {children}
        </button>
    );
}

export default Button;
