
import { useEffect, useId, useRef } from "react";
import type { ReactNode } from "react";
import "./Modal.css";

interface ModalProps {
    open?: boolean;
    isOpen?: boolean;
    onClose: () => void;
    title?: string;
    children: ReactNode;
    className?: string;
    closable?: boolean;
}

function Modal({
                   open,
                   isOpen,
                   onClose,
                   title,
                   children,
                   className = "",
                   closable = true,
               }: ModalProps) {
    const dialogRef = useRef<HTMLDialogElement>(null);
    const titleId = useId();
    const visible = open ?? isOpen ?? false;

    useEffect(() => {
        const dialog = dialogRef.current;

        if (!dialog) return;

        if (visible && !dialog.open) {
            dialog.showModal();
        } else if (!visible && dialog.open) {
            dialog.close();
        }
    }, [visible]);

    return (
        <dialog
            ref={dialogRef}
            className={`modal ${className}`}
            aria-labelledby={title ? titleId : undefined}
            aria-label={title ? undefined : "안내"}
            onCancel={(event) => {
                event.preventDefault();

                if (closable) {
                    onClose();
                }
            }}
        >
            <header className="modal-header">
                <h2 id={titleId}>{title}</h2>

                {closable && (
                    <button
                        type="button"
                        className="modal-close"
                        aria-label="모달 닫기"
                        onClick={onClose}
                    >
                        ×
                    </button>
                )}
            </header>

            <div className="modal-content">
                {children}
            </div>
        </dialog>
    );
}

export default Modal;
