package watering

import "errors"

// Erros de negócio do domínio de regas. Os handlers HTTP traduzem cada um
// deles para o status HTTP apropriado.
var (
	// ErrWateringNotFound também é retornado quando a rega existe mas é de uma
	// planta de outro usuário, para não vazar a existência dela.
	ErrWateringNotFound = errors.New("rega não encontrada")

	// ErrInvalidPlant indica que a planta informada não existe ou pertence a
	// outro usuário.
	ErrInvalidPlant = errors.New("planta informada não encontrada")

	// ErrArchivedPlant indica que a planta informada está arquivada (inativa) e
	// não aceita regas novas.
	ErrArchivedPlant = errors.New("planta arquivada não aceita novas regas")

	// ErrArchivedPlantReadOnly indica uma tentativa de editar ou excluir uma
	// rega de planta arquivada: essas regas são somente leitura.
	ErrArchivedPlantReadOnly = errors.New("regas de planta arquivada não podem ser editadas nem excluídas")

	// ErrPerformedAtInFuture indica uma rega com data no futuro.
	ErrPerformedAtInFuture = errors.New("a data da rega não pode estar no futuro")
)
